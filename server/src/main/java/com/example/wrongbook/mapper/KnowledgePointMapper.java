package com.example.wrongbook.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.wrongbook.entity.KnowledgePoint;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface KnowledgePointMapper extends BaseMapper<KnowledgePoint> {
    @Select("SELECT * FROM knowledge_point WHERE id = #{id} FOR UPDATE")
    KnowledgePoint selectByIdForUpdate(@Param("id") Long id);
}
