package com.example.wrongbook.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.wrongbook.entity.VariantQuestion;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface VariantQuestionMapper extends BaseMapper<VariantQuestion> {
    @Select("SELECT * FROM variant_question WHERE id = #{id} FOR UPDATE")
    VariantQuestion selectByIdForUpdate(@Param("id") Long id);
}
