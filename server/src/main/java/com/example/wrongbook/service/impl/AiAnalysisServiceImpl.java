package com.example.wrongbook.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.example.wrongbook.common.BizException;
import com.example.wrongbook.common.ResultCode;
import com.example.wrongbook.common.UserContext;
import com.example.wrongbook.entity.AiAnalysis;
import com.example.wrongbook.entity.KnowledgePoint;
import com.example.wrongbook.entity.Question;
import com.example.wrongbook.mapper.AiAnalysisMapper;
import com.example.wrongbook.mapper.KnowledgePointMapper;
import com.example.wrongbook.mapper.QuestionMapper;
import com.example.wrongbook.service.AiAnalysisService;
import com.example.wrongbook.service.EmbeddingService;
import com.example.wrongbook.service.LlmClient;
import com.example.wrongbook.service.MessageService;
import com.example.wrongbook.service.RagService;
import com.example.wrongbook.util.QuestionContent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientResponseException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AiAnalysisServiceImpl implements AiAnalysisService {

    private final AiAnalysisMapper aiAnalysisMapper;
    private final QuestionMapper questionMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final EmbeddingService embeddingService;
    private final RagService ragService;
    private final LlmClient llmClient;
    private final ObjectMapper objectMapper;
    private final MessageService messageService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    @Qualifier("aiTaskExecutor")
    private final Executor aiTaskExecutor;

    @Override
    public void trigger(Long questionId) {
        AiAnalysis attempt = transactionTemplate.execute(status -> {
            // 同一道题只排队一次。重新解析使用新记录编号，旧任务不得接管新请求。
            requireOwnQuestion(questionMapper.selectByIdForUpdate(questionId));
            AiAnalysis previous = findByQuestionId(questionId);
            if (previous != null && previous.getStatus() == 0) {
                return null;
            }
            llmClient.verifyReady();
            if (previous != null) {
                aiAnalysisMapper.deleteById(previous.getId());
            }
            AiAnalysis record = new AiAnalysis();
            record.setQuestionId(questionId);
            record.setStatus(0);
            aiAnalysisMapper.insert(record);
            return record;
        });
        if (attempt == null) return;

        try {
            aiTaskExecutor.execute(() -> doAnalyze(attempt));
        } catch (RejectedExecutionException e) {
            markFailed(attempt);
            throw new BizException(503, "解析任务繁忙，请稍后重试");
        }
    }

    @Override
    public AiAnalysis getByQuestion(Long questionId) {
        requireOwnQuestion(questionMapper.selectById(questionId));
        return findByQuestionId(questionId);
    }

    private void doAnalyze(AiAnalysis record) {
        Long questionId = record.getQuestionId();
        try {
            Question question = questionMapper.selectById(questionId);
            if (question == null || !isActiveRecord(record)) {
                log.info("AI 解析任务已失效，忽略执行，questionId={}", questionId);
                return;
            }
            // 1. 计算题干向量；完成前只保存在当前输入快照中
            List<Double> vector = embeddingService.embed(question.getStem());
            String embedding = objectMapper.writeValueAsString(vector);
            question.setEmbedding(embedding);
            // 2. RAG 检索同科目相似参考题
            List<Question> references = ragService.retrieveSimilar(question, 3);
            // 3. 组装提示词（含该科目二级考点候选）并调用大模型
            List<KnowledgePoint> candidates = knowledgePointMapper.selectList(
                    new LambdaQueryWrapper<KnowledgePoint>()
                            .eq(KnowledgePoint::getSubjectId, question.getSubjectId())
                            .ne(KnowledgePoint::getParentId, 0));
            String prompt = buildPrompt(question, candidates, references);
            String content = llmClient.chat(prompt);
            // 4. 解析结构化 JSON 结果
            StructuredAnalysis structured = parseStructuredAnalysis(content, candidates);
            Long knowledgePointId = structured.knowledgePointId();
            Integer difficulty = structured.difficulty();
            String errorCause = structured.errorCause();
            String analysis = structured.analysis();
            String referenceIds = objectMapper.writeValueAsString(
                    references.stream().map(Question::getId).collect(Collectors.toList()));
            String llmModel = llmClient.model();
            boolean completed = Boolean.TRUE.equals(transactionTemplate.execute(status -> {
                // 模型调用期间管理员可能删除候选考点。与删除事务互斥，避免悬空引用。
                KnowledgePoint point = knowledgePointMapper.selectByIdForUpdate(knowledgePointId);
                if (point == null || !question.getSubjectId().equals(point.getSubjectId())
                        || point.getParentId() == 0) {
                    throw new IllegalStateException("所选考点已经失效");
                }
                int questionRows = questionMapper.update(null, matchingInput(question)
                        .set(Question::getEmbedding, embedding)
                        .set(Question::getKnowledgePointId, knowledgePointId)
                        .set(Question::getDifficulty, difficulty));
                if (questionRows != 1) {
                    status.setRollbackOnly();
                    return false;
                }
                int analysisRows = aiAnalysisMapper.update(null, new LambdaUpdateWrapper<AiAnalysis>()
                        .eq(AiAnalysis::getId, record.getId())
                        .eq(AiAnalysis::getQuestionId, questionId)
                        .eq(AiAnalysis::getStatus, 0)
                        .set(AiAnalysis::getKnowledgePointId, knowledgePointId)
                        .set(AiAnalysis::getErrorCause, errorCause)
                        .set(AiAnalysis::getAnalysis, analysis)
                        .set(AiAnalysis::getReferenceIds, referenceIds)
                        .set(AiAnalysis::getLlmModel, llmModel)
                        .set(AiAnalysis::getStatus, 1));
                if (analysisRows != 1) {
                    status.setRollbackOnly();
                    return false;
                }
                messageService.send(question.getUserId(), "system", "错题解析完成",
                        "你录入的错题已完成 AI 解析，归类知识点为「" + point.getName()
                                + "」，难度 " + difficulty + "，前往错题详情页查看。");
                return true;
            }));
            if (!completed) {
                log.info("AI 解析任务输入已过期，放弃回写，questionId={}", questionId);
            }
        } catch (Exception e) {
            logAiFailure(questionId, e);
            markFailed(record);
        }
    }

    private int markFailed(AiAnalysis record) {
        return aiAnalysisMapper.update(null, new LambdaUpdateWrapper<AiAnalysis>()
                .eq(AiAnalysis::getId, record.getId())
                .eq(AiAnalysis::getQuestionId, record.getQuestionId())
                .eq(AiAnalysis::getStatus, 0)
                .set(AiAnalysis::getStatus, 2));
    }

    private boolean isActiveRecord(AiAnalysis record) {
        AiAnalysis current = aiAnalysisMapper.selectById(record.getId());
        return current != null && current.getStatus() == 0
                && current.getQuestionId().equals(record.getQuestionId());
    }

    private LambdaUpdateWrapper<Question> matchingInput(Question question) {
        LambdaUpdateWrapper<Question> wrapper = new LambdaUpdateWrapper<Question>()
                .eq(Question::getId, question.getId())
                .eq(Question::getSubjectId, question.getSubjectId())
                .eq(Question::getUserId, question.getUserId())
                .apply("BINARY stem = BINARY {0}", question.getStem());
        if (question.getAnswer() == null) {
            wrapper.isNull(Question::getAnswer);
        } else {
            wrapper.apply("BINARY answer = BINARY {0}", question.getAnswer());
        }
        return wrapper;
    }

    private String buildPrompt(Question question, List<KnowledgePoint> candidates, List<Question> references) {
        StringBuilder sb = new StringBuilder();
        sb.append(MockLlmClient.TASK_ANALYZE).append("（RAG）\n");
        sb.append("题干：").append(QuestionContent.plainText(question.getStem())).append("\n");
        if (question.getAnswer() != null) {
            sb.append("答案：").append(question.getAnswer()).append("\n");
        }
        sb.append("候选知识点：\n");
        for (KnowledgePoint kp : candidates) {
            sb.append(kp.getId()).append(':').append(kp.getName()).append("\n");
        }
        sb.append("参考题目：\n");
        for (Question ref : references) {
            String stem = QuestionContent.plainText(ref.getStem());
            sb.append("- ").append(stem.length() > 50 ? stem.substring(0, 50) + "…" : stem).append("\n");
        }
        sb.append("输出要求（必须全部满足）：\n");
        sb.append("1. 只输出一个 JSON 对象，不得输出解释、Markdown 或嵌套包装；\n");
        sb.append("2. 必须且仅使用 knowledgePointId、errorCause、analysis、difficulty 四个字段；\n");
        sb.append("3. knowledgePointId 必须是候选知识点中的数字 ID，不得写名称或字符串；\n");
        sb.append("4. errorCause 与 analysis 必须是非空中文字符串；\n");
        sb.append("5. difficulty 必须是 1-5 的数字整数，不得写中文或字符串；\n");
        sb.append("严格按此结构输出：")
                .append("{\"knowledgePointId\":候选数字ID,\"errorCause\":\"错因\",\"analysis\":\"解析\",\"difficulty\":3}");
        return sb.toString();
    }

    private StructuredAnalysis parseStructuredAnalysis(
            String content, List<KnowledgePoint> candidates) throws Exception {
        JsonNode json = ModelJson.parse(objectMapper, stripMarkdownFence(content));
        if (!json.isObject()) {
            throw new IllegalArgumentException("AI 解析响应根节点必须是 JSON 对象");
        }
        if (json.size() != 4
                || !json.has("knowledgePointId")
                || !json.has("errorCause")
                || !json.has("analysis")
                || !json.has("difficulty")) {
            throw new IllegalArgumentException("AI 解析响应字段必须与约定结构完全一致");
        }
        JsonNode knowledgePoint = json.get("knowledgePointId");
        JsonNode difficulty = json.get("difficulty");
        JsonNode errorCause = json.get("errorCause");
        JsonNode analysis = json.get("analysis");
        Set<Long> candidateIds = candidates.stream().map(KnowledgePoint::getId).collect(Collectors.toSet());
        if (knowledgePoint == null || !knowledgePoint.isIntegralNumber()
                || !knowledgePoint.canConvertToLong()
                || !candidateIds.contains(knowledgePoint.asLong())) {
            throw new IllegalArgumentException("AI 解析知识点必须属于当前候选集合");
        }
        if (difficulty == null || !difficulty.isIntegralNumber()
                || !difficulty.canConvertToInt()
                || difficulty.asInt() < 1 || difficulty.asInt() > 5) {
            throw new IllegalArgumentException("AI 解析难度必须是 1-5 的整数");
        }
        if (errorCause == null || !errorCause.isTextual() || !StringUtils.hasText(errorCause.asText())
                || !containsHanText(errorCause.asText())) {
            throw new IllegalArgumentException("AI 解析错因不能为空");
        }
        if (analysis == null || !analysis.isTextual() || !StringUtils.hasText(analysis.asText())
                || !containsHanText(analysis.asText())) {
            throw new IllegalArgumentException("AI 解析内容不能为空");
        }
        return new StructuredAnalysis(
                knowledgePoint.asLong(), errorCause.asText().trim(), analysis.asText().trim(), difficulty.asInt());
    }

    private boolean containsHanText(String value) {
        return value.codePoints().anyMatch(codePoint ->
                Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN);
    }

    /** 兼容真实大模型可能输出的 ```json 包裹 */
    private String stripMarkdownFence(String content) {
        String s = content.trim();
        if (s.startsWith("```")) {
            log.warn("AI 解析响应包含 Markdown 代码块，已进行兼容清理");
            s = s.replaceFirst("(?i)^```\\s*(?:json)?\\s*", "")
                    .replaceFirst("\\s*```$", "");
        }
        return s;
    }

    private void logAiFailure(Long questionId, Exception failure) {
        if (failure instanceof RestClientResponseException responseException) {
            log.error("AI 解析请求失败，questionId={}，httpStatus={}，errorType={}",
                    questionId, responseException.getStatusCode().value(),
                    failure.getClass().getSimpleName());
            return;
        }
        if (failure instanceof IllegalArgumentException) {
            log.error("AI 解析结构校验失败，questionId={}，errorType={}",
                    questionId, failure.getClass().getSimpleName());
            return;
        }
        log.error("AI 解析失败，questionId={}，errorType={}",
                questionId, failure.getClass().getSimpleName());
    }

    private record StructuredAnalysis(
            Long knowledgePointId, String errorCause, String analysis, Integer difficulty) {
    }

    private AiAnalysis findByQuestionId(Long questionId) {
        var query = new LambdaQueryWrapper<AiAnalysis>().eq(AiAnalysis::getQuestionId, questionId);
        AiAnalysis current = aiAnalysisMapper.selectOne(query);
        // 进程异常退出会丢失内存队列。超过一小时的未完成任务在下次访问时允许重试。
        if (current != null && current.getStatus() == 0
                && current.getCreateTime().isBefore(LocalDateTime.now(clock).minusHours(1))) {
            if (markFailed(current) == 0) return aiAnalysisMapper.selectOne(query);
            current.setStatus(2);
        }
        return current;
    }

    private void requireOwnQuestion(Question question) {
        if (question == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "错题不存在");
        }
        if (!"admin".equals(UserContext.getRole()) && !question.getUserId().equals(UserContext.getUserId())) {
            throw new BizException(ResultCode.FORBIDDEN.getCode(), "无权访问该错题");
        }
    }
}
