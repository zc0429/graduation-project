-- ============================================================
-- 开发与测试演示数据，只为尚未初始化的数据库填充一次。
-- 账号密码均为 123456（BCrypt 加密存储）
-- ============================================================

-- 不能只依赖 INSERT IGNORE。管理员删除的初始考点，在重启后应继续保持删除。
-- 部分恢复时可能仅保留业务记录，避免演示账号沿用这些记录的用户编号。
SET @seed_wrongbook_demo = NOT EXISTS (SELECT id FROM `user`)
    AND NOT EXISTS (SELECT id FROM `subject`)
    AND NOT EXISTS (SELECT id FROM `knowledge_point`)
    AND NOT EXISTS (SELECT id FROM `announcement`)
    AND NOT EXISTS (SELECT id FROM `question`)
    AND NOT EXISTS (SELECT id FROM `ai_analysis`)
    AND NOT EXISTS (SELECT id FROM `variant_question`)
    AND NOT EXISTS (SELECT id FROM `review_plan`)
    AND NOT EXISTS (SELECT id FROM `practice_record`)
    AND NOT EXISTS (SELECT id FROM `message`)
    AND NOT EXISTS (SELECT id FROM `learning_content`);

-- 用户：1 管理员、1 教师、1 学生（演示用）
INSERT IGNORE INTO `user` (id, username, password, nickname, role, class_name)
SELECT * FROM (
    SELECT 1 AS id, 'admin' AS username, '$2b$10$6mhKfLIf7KUtNEjgVUKvPeVAliH9a.QxgMnn8cMYhrvrh.lTs609G' AS password, '系统管理员' AS nickname, 'admin' AS role, NULL AS class_name
    UNION ALL SELECT 2, 'teacher', '$2b$10$6mhKfLIf7KUtNEjgVUKvPeVAliH9a.QxgMnn8cMYhrvrh.lTs609G', '王老师',     'teacher', NULL
    UNION ALL SELECT 3, 'student', '$2b$10$6mhKfLIf7KUtNEjgVUKvPeVAliH9a.QxgMnn8cMYhrvrh.lTs609G', '小明',       'student', '2023级软件工程1班'
) AS seed WHERE @seed_wrongbook_demo;

-- 科目
INSERT IGNORE INTO `subject` (id, name, code, sort)
SELECT * FROM (
    SELECT 1 AS id, '数学' AS name, 'MATH' AS code, 1 AS sort
    UNION ALL SELECT 2, '物理', 'PHYSICS', 2
    UNION ALL SELECT 3, '英语', 'ENGLISH', 3
) AS seed WHERE @seed_wrongbook_demo;

-- 知识点（一级章节 parent_id=0，二级考点 parent_id=章节 id）
INSERT IGNORE INTO `knowledge_point` (id, subject_id, parent_id, name, sort)
SELECT * FROM (
    SELECT 1 AS id, 1 AS subject_id, 0 AS parent_id, '函数' AS name, 1 AS sort
    UNION ALL SELECT 2,  1, 1, '一次函数', 1
    UNION ALL SELECT 3,  1, 1, '二次函数', 2
    UNION ALL SELECT 4,  1, 0, '几何',   2
    UNION ALL SELECT 5,  1, 4, '三角形全等', 1
    UNION ALL SELECT 6,  1, 4, '圆的性质',  2
    UNION ALL SELECT 7,  2, 0, '力学',   1
    UNION ALL SELECT 8,  2, 7, '牛顿第二定律', 1
    UNION ALL SELECT 9,  2, 7, '摩擦力',    2
    UNION ALL SELECT 10, 2, 0, '电学',   2
    UNION ALL SELECT 11, 2, 10, '欧姆定律', 1
    UNION ALL SELECT 12, 3, 0, '语法',   1
    UNION ALL SELECT 13, 3, 12, '定语从句', 1
    UNION ALL SELECT 14, 3, 12, '动词时态', 2
) AS seed WHERE @seed_wrongbook_demo;

-- 公告
INSERT IGNORE INTO `announcement` (id, title, content, publisher_id)
SELECT * FROM (
    SELECT 1 AS id, '欢迎使用 AI 错题分析与学习推荐系统' AS title, '系统支持错题录入、AI 解析、相似题与变式题推荐、固定节点复习计划与学情报告。首次使用请先完善个人信息。' AS content, 1 AS publisher_id
) AS seed WHERE @seed_wrongbook_demo;
