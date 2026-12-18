package com.example.wrongbook.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 只接受一份结构化结果，避免重复键覆盖或只读取第一个 JSON 值。 */
final class ModelJson {
    private ModelJson() {}

    static JsonNode parse(ObjectMapper mapper, String content) throws JsonProcessingException {
        return mapper.reader()
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .readTree(content);
    }
}
