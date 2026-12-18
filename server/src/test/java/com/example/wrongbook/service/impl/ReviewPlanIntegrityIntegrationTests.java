package com.example.wrongbook.service.impl;

import com.example.wrongbook.common.BizException;
import com.example.wrongbook.common.LoginUser;
import com.example.wrongbook.common.UserContext;
import com.example.wrongbook.dto.QuestionRequest;
import com.example.wrongbook.service.QuestionService;
import com.example.wrongbook.service.ReviewPlanService;
import com.example.wrongbook.vo.ReviewPlanVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
class ReviewPlanIntegrityIntegrationTests {
    private static final LoginUser OWNER = new LoginUser(990810L, "student");
    @Autowired ReviewPlanService reviews;
    @Autowired QuestionService questions;
    @Autowired JdbcTemplate db;
    private long questionId;
    private long planId;

    @BeforeEach
    void create() {
        UserContext.set(OWNER);
        QuestionRequest request = new QuestionRequest();
        request.setSubjectId(1L);
        request.setStem("复习校验");
        questionId = questions.create(request);
        planId = db.queryForObject("SELECT id FROM review_plan WHERE question_id=? AND review_stage=1",
                Long.class, questionId);
    }

    @AfterEach
    void cleanup() {
        UserContext.clear();
        db.update("DELETE FROM review_plan WHERE question_id=?", questionId);
        db.update("DELETE FROM question WHERE id=?", questionId);
    }

    @Test
    void fiveDatesMatchBusinessDayAndCannotBeCompletedEarly() {
        var dates = db.queryForList("SELECT plan_date FROM review_plan WHERE question_id=? ORDER BY review_stage",
                LocalDate.class, questionId);
        LocalDate day = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        assertThat(dates).containsExactly(day.plusDays(1), day.plusDays(2), day.plusDays(4),
                day.plusDays(7), day.plusDays(15));
        assertThat(reviews.today()).isEmpty();
        assertThatThrownBy(() -> reviews.finish(planId)).isInstanceOf(BizException.class).hasMessageContaining("未到");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM review_plan WHERE question_id=? AND status=0 AND finish_time IS NULL",
                Integer.class, questionId)).isEqualTo(5);
    }

    @Test
    void onlyOneOfFiveSimultaneousCompletionsSucceeds() throws Exception {
        db.update("UPDATE review_plan SET plan_date=CURDATE() WHERE id=?", planId);
        var ready = new CountDownLatch(5);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(5)) {
            var outcomes = new ArrayList<Future<String>>();
            for (int i = 0; i < 5; i++) {
                outcomes.add(pool.submit(() -> {
                    UserContext.set(OWNER);
                    try {
                        ready.countDown();
                        assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                        reviews.finish(planId);
                        return "成功";
                    } catch (BizException e) {
                        return e.getMessage();
                    } finally {
                        UserContext.clear();
                    }
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var results = new ArrayList<String>();
            for (var outcome : outcomes) results.add(outcome.get(10, TimeUnit.SECONDS));
            assertThat(results).containsOnlyOnce("成功").containsOnly("成功", "该复习任务已完成");
        }
        assertThat(reviews.today()).isEmpty();
        assertThat(db.queryForObject("SELECT status=1 AND finish_time IS NOT NULL FROM review_plan WHERE id=?",
                Boolean.class, planId)).isTrue();
    }

    @Test
    void overduePlanCanBeFinishedWithoutCreatingAPractice() {
        db.update("UPDATE review_plan SET plan_date=CURDATE()-INTERVAL 1 DAY, status=2 WHERE id=?", planId);
        assertThat(reviews.today()).extracting(ReviewPlanVO::getId).containsExactly(planId);
        reviews.finish(planId);
        assertThat(reviews.today()).isEmpty();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM practice_record WHERE question_id=?",
                Integer.class, questionId)).isZero();
    }

    @Test
    void invalidLogicalReferenceNeitherExposesAnotherStudentsStemNorCompletes() {
        db.update("UPDATE review_plan SET plan_date=CURDATE() WHERE id=?", planId);
        db.update("UPDATE question SET user_id=990811 WHERE id=?", questionId);
        assertThat(reviews.today()).isEmpty();
        assertThatThrownBy(() -> reviews.finish(planId)).isInstanceOf(BizException.class);
        assertThat(db.queryForObject("SELECT status FROM review_plan WHERE id=?", Integer.class, planId)).isZero();
    }
}
