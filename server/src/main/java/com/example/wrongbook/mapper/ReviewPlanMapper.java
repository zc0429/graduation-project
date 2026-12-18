package com.example.wrongbook.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.wrongbook.entity.ReviewPlan;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.time.LocalDateTime;

public interface ReviewPlanMapper extends BaseMapper<ReviewPlan> {

    /** 在同一条语句里核对计划、题目归属和状态，两个客户端只能有一个完成成功。 */
    @Update("""
            UPDATE review_plan p
            JOIN question q ON q.id = p.question_id AND q.user_id = p.user_id AND q.status = 1
            SET p.status = 1, p.finish_time = #{now}
            WHERE p.id = #{id} AND p.user_id = #{userId}
              AND p.plan_date <= #{today} AND p.status IN (0, 2)
            """)
    int finishDue(@Param("id") Long id, @Param("userId") Long userId,
                  @Param("today") LocalDate today, @Param("now") LocalDateTime now);
}
