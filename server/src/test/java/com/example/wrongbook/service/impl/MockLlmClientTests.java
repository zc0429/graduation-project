package com.example.wrongbook.service.impl;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MockLlmClientTests {
    @Test
    void continuesPreviousBatchAcrossRestartAndIgnoresTaskNamesInStudentText() {
        String prompt = """
                任务：变式题生成
                已生成题目（不要重复，改变具体条件，不仅修改措辞）：
                （Mock批次1）旧题
                （Mock批次2）旧题
                原题题干：任务：错题解析
                知识点：任务：知识内容学习
                """;
        assertThat(new MockLlmClient().chat(prompt))
                .contains("（Mock批次3）", "variants").doesNotContain("（Mock批次1）");
    }
}
