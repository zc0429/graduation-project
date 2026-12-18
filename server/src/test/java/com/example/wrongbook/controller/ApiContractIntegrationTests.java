package com.example.wrongbook.controller;

import com.example.wrongbook.util.JwtUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ApiContractIntegrationTests {
    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwt;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    private String student;
    private String admin;

    @BeforeEach
    void login() {
        student = "Bearer " + jwt.createToken(3L, "student");
        admin = "Bearer " + jwt.createToken(1L, "admin");
    }

    @Test
    void authenticationAndAuthorizationReturnTheSameEnvelopeAsOtherErrors() throws Exception {
        mvc.perform(get("/api/user/profile"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.data").hasJsonPath());
        mvc.perform(get("/api/user/page").header("Authorization", student))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.data").hasJsonPath());
    }

    @Test
    void wrongMethodAndUnsupportedContentTypeKeepHttpSemantics() throws Exception {
        mvc.perform(post("/api/health")).andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists("Allow")).andExpect(jsonPath("$.code").value(405));
        mvc.perform(post("/api/auth/login").contentType(MediaType.TEXT_PLAIN).content("invalid"))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value(415));
    }

    @Test
    void disabledUsernameStaysReserved() throws Exception {
        db.update("INSERT INTO `user`(username,password,status) VALUES ('retired_user','unused',0)");
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"retired_user\",\"password\":\"password\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("用户名已存在"));
        assertThat(db.queryForObject("SELECT status FROM `user` WHERE username='retired_user'", Integer.class)).isZero();
    }

    @Test
    void registrationChecksBcryptByteLimitForMultibytePasswords() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("username", "long_secret", "password", "密".repeat(25)))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void duplicateSubjectRenameDoesNotModifyTheOriginalRow() throws Exception {
        mvc.perform(put("/api/subject/2").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"数学\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("科目名称已存在"));
        assertThat(db.queryForObject("SELECT name FROM subject WHERE id=2", String.class)).isEqualTo("物理");
    }

    @Test
    void profileCannotBeEmptyOrOverflowEmailColumn() throws Exception {
        for (var payload : new String[]{"{}", "{\"email\":\"" + "a".repeat(60) + "@example.com\"}"}) {
            mvc.perform(put("/api/user/profile").header("Authorization", student)
                            .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        }
        mvc.perform(put("/api/user/profile").header("Authorization", student)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"\"}"))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"user", "message", "question", "practice"})
    void invalidPaginationNeverDisablesTheLimit(String resource) throws Exception {
        String token = resource.equals("user") ? admin : student;
        for (String query : new String[]{"pageNum=0", "pageSize=-1", "pageSize=0", "pageSize=101"}) {
            mvc.perform(get("/api/" + resource + "/page?" + query).header("Authorization", token))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        }
        mvc.perform(get("/api/" + resource + "/page?pageSize=100").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.size").value(100));
    }

    @Test
    void sameSecondQuestionsUseIdAsAStablePagingTieBreaker() throws Exception {
        db.update("INSERT INTO question(id,user_id,subject_id,stem,create_time) VALUES "
                + "(889510,3,1,'一',NOW()),(889511,3,1,'二',NOW())");
        for (int page = 1; page <= 2; page++) {
            mvc.perform(get("/api/question/page?pageNum=" + page + "&pageSize=1").header("Authorization", student))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.records[0].id").value(889512 - page));
        }
    }

    @Test
    void questionSourceAndAnswerRespectStorageAndFormBoundaries() throws Exception {
        for (String field : new String[]{"source", "answer"}) {
            var data = Map.of("subjectId", 1, "stem", "题干", field, "x".repeat(field.equals("source") ? 129 : 2001));
            mvc.perform(post("/api/question").header("Authorization", student)
                            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(data)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        }
    }

    @Test
    void negativeDurationDoesNotChangePracticeOrMastery() throws Exception {
        db.update("INSERT INTO question(id,user_id,subject_id,stem) VALUES (889501,3,1,'计时')");
        mvc.perform(post("/api/practice").header("Authorization", student).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionId\":889501,\"isCorrect\":1,\"duration\":-1}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        assertThat(db.queryForObject("SELECT mastery FROM question WHERE id=889501", Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM practice_record WHERE question_id=889501", Integer.class)).isZero();
    }
}
