package com.example.wrongbook.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class PracticeRequest {

    /** 重做的错题（与 variantId 二选一） */
    private Long questionId;

    /** 作答的变式题（与 questionId 二选一） */
    private Long variantId;

    @Size(max = 2000, message = "作答内容最长 2000 字")
    private String userAnswer;

    /** 是否正确：1 正确，0 错误 */
    @NotNull(message = "作答结果不能为空")
    private Integer isCorrect;

    /** 作答用时（秒） */
    @PositiveOrZero(message = "作答用时不能为负数")
    private Integer duration;
}
