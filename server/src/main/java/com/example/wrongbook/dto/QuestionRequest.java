package com.example.wrongbook.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class QuestionRequest {

    @NotNull(message = "所属科目不能为空")
    private Long subjectId;

    @NotBlank(message = "题干不能为空")
    private String stem;

    @Size(max = 2000, message = "答案最长 2000 字")
    private String answer;

    @Size(max = 128, message = "题目来源最长 128 字")
    private String source;

    /** 题目图片（Base64，由录入/修改接口一并接收，服务端落盘本地） */
    private String imageBase64;
}
