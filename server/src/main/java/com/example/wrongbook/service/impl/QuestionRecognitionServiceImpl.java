package com.example.wrongbook.service.impl;

import com.example.wrongbook.common.BizException;
import com.example.wrongbook.config.ImageRecognitionProperties;
import com.example.wrongbook.dto.QuestionRecognitionRequest;
import com.example.wrongbook.entity.Subject;
import com.example.wrongbook.service.QuestionRecognitionClient;
import com.example.wrongbook.service.QuestionRecognitionService;
import com.example.wrongbook.service.SubjectService;
import com.example.wrongbook.util.QuestionImage;
import com.example.wrongbook.vo.QuestionRecognitionResult;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class QuestionRecognitionServiceImpl implements QuestionRecognitionService {

    private final ImageRecognitionProperties properties;
    private final ObjectProvider<QuestionRecognitionClient> recognitionClientProvider;
    private final SubjectService subjectService;

    @Override
    public QuestionRecognitionResult recognize(QuestionRecognitionRequest request) {
        if (!properties.isEnabled()) {
            throw new BizException("图片识别功能未启用，可继续手工录入");
        }
        QuestionImage.validateForRecognition(request.getImageBase64(), properties.getMaxImageBytes());

        List<Subject> subjects = subjectService.list();
        Map<String, Subject> subjectsByName = new LinkedHashMap<>();
        for (Subject subject : subjects) {
            if (subject.getId() != null && StringUtils.hasText(subject.getName())) {
                subjectsByName.put(normalizeSubjectName(subject.getName()), subject);
            }
        }
        if (subjectsByName.isEmpty()) {
            throw new BizException("当前没有可用科目，请先手工维护科目");
        }

        QuestionRecognitionClient client = recognitionClientProvider.getIfAvailable();
        if (client == null) {
            throw new BizException("图片识别服务未就绪，可继续手工录入");
        }
        QuestionRecognitionClient.Extraction extraction = client.recognize(
                request.getImageBase64(),
                subjects.stream().map(Subject::getName).filter(StringUtils::hasText).toList());

        Subject matchedSubject = StringUtils.hasText(extraction.subjectName())
                ? subjectsByName.get(normalizeSubjectName(extraction.subjectName()))
                : null;
        return new QuestionRecognitionResult(
                matchedSubject == null ? null : matchedSubject.getId(),
                matchedSubject == null ? null : matchedSubject.getName(),
                extraction.stem(),
                emptyToNull(extraction.studentAnswer()),
                emptyToNull(extraction.source()));
    }

    private String normalizeSubjectName(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private String emptyToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
