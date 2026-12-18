package com.example.wrongbook.service.impl;

import com.example.wrongbook.common.LoginUser;
import com.example.wrongbook.common.UserContext;
import com.example.wrongbook.dto.QuestionRequest;
import com.example.wrongbook.service.QuestionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class QuestionImageTransactionTests {
    private static final String PNG = "data:image/png;base64,iVBORw0KGgo=";
    private static final String GIF = "data:image/gif;base64,R0lGODlh";

    @TempDir static Path uploadDir;
    @Autowired private QuestionService questions;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;
    private Long id;

    @DynamicPropertySource
    static void useTempDirectory(DynamicPropertyRegistry registry) {
        registry.add("app.upload-dir", () -> uploadDir.toString());
    }

    @BeforeEach
    void login() {
        UserContext.set(new LoginUser(97502L, "student"));
    }

    @AfterEach
    void clean() throws IOException {
        UserContext.clear();
        if (id != null) {
            jdbc.update("DELETE FROM review_plan WHERE question_id=?", id);
            jdbc.update("DELETE FROM question WHERE id=?", id);
        }
        try (var files = Files.walk(uploadDir)) {
            for (Path path : files.filter(Files::isRegularFile).toList()) Files.deleteIfExists(path);
        }
    }

    @Test
    void rollbackOfOuterTransactionRemovesNewFile() throws IOException {
        transactions.executeWithoutResult(status -> {
            id = questions.create(request(PNG));
            status.setRollbackOnly();
        });
        assertFileCount(0);
    }

    @Test
    void replaceAndDeleteOnlyDiscardOldFileAfterCommit() throws IOException {
        id = questions.create(request(PNG));
        transactions.executeWithoutResult(status -> {
            questions.update(id, request(GIF));
            status.setRollbackOnly();
        });
        assertThat(questions.detail(id).getImageUrl()).isEqualTo(PNG);
        assertFileCount(1);

        questions.update(id, request(GIF));
        assertThat(questions.detail(id).getImageUrl()).isEqualTo(GIF);
        assertFileCount(1);

        transactions.executeWithoutResult(status -> {
            questions.remove(id);
            status.setRollbackOnly();
        });
        assertThat(questions.detail(id).getImageUrl()).isEqualTo(GIF);
        questions.remove(id);
        assertFileCount(0);
    }

    private void assertFileCount(long expected) throws IOException {
        try (var files = Files.walk(uploadDir)) {
            assertThat(files.filter(Files::isRegularFile).count()).isEqualTo(expected);
        }
    }

    private QuestionRequest request(String data) {
        var input = new QuestionRequest();
        input.setSubjectId(1L);
        input.setStem("题图事务测试");
        input.setImageBase64(data);
        return input;
    }
}
