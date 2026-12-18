package com.example.wrongbook.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.wrongbook.common.BizException;
import com.example.wrongbook.common.ResultCode;
import com.example.wrongbook.dto.SubjectRequest;
import com.example.wrongbook.entity.Subject;
import com.example.wrongbook.mapper.SubjectMapper;
import com.example.wrongbook.service.SubjectService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class SubjectServiceImpl implements SubjectService {

    private final SubjectMapper subjectMapper;

    @Override
    public List<Subject> list() {
        return subjectMapper.selectList(new LambdaQueryWrapper<Subject>().orderByAsc(Subject::getSort));
    }

    @Override
    public Long add(SubjectRequest request) {
        Subject subject = new Subject();
        subject.setName(request.getName());
        subject.setCode(request.getCode());
        subject.setSort(request.getSort() == null ? 0 : request.getSort());
        try {
            subjectMapper.insert(subject);
        } catch (DuplicateKeyException e) {
            throw new BizException("科目名称已存在");
        }
        return subject.getId();
    }

    @Override
    public void update(Long id, SubjectRequest request) {
        Subject exist = subjectMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "科目不存在");
        }
        Subject subject = new Subject();
        subject.setId(id);
        subject.setName(request.getName());
        subject.setCode(request.getCode());
        subject.setSort(request.getSort());
        try {
            subjectMapper.updateById(subject);
        } catch (DuplicateKeyException e) {
            throw new BizException("科目名称已存在");
        }
    }
}
