"""Reproduce the ten database readbacks in table 8.5 on a local Mock instance."""
import json

from audit_support import RUN, call, connect


def snapshot(db, qid):
    with db.cursor() as cursor:
        cursor.execute("""
            SELECT (SELECT COUNT(*) FROM learning_content WHERE question_id=%s) knowledge_rows,
                   (SELECT COUNT(*) FROM variant_question WHERE question_id=%s) variant_rows,
                   (SELECT COUNT(*) FROM practice_record p LEFT JOIN variant_question v ON p.variant_id=v.id
                    WHERE p.question_id=%s OR v.question_id=%s) practice_rows,
                   (SELECT COUNT(*) FROM review_plan WHERE question_id=%s) plan_rows,
                   (SELECT mastery FROM question WHERE id=%s) mastery
            """, (qid,) * 6)
        return cursor.fetchone()


def main():
    _, login = call('/auth/login', 'POST', {'username': 'student', 'password': '123456'})
    token = login['data']['token']
    rows = []

    def send(path, data=None, method='POST'):
        status, body = call(path, method, data, token)
        assert status == 200 and body['code'] == 0, (path, status, body.get('message'))
        return body['data']

    db = connect()
    qid = send('/question', {'subjectId': 1, 'stem': '求函数 y=x² 在区间 [0,2] 上的值域。',
                              'answer': '[0,4]', 'source': '专项 API 回读，Mock 模型'})

    def record(step, response, expected):
        values = snapshot(db, qid)
        actual = tuple(values[key] for key in ('knowledge_rows', 'variant_rows', 'practice_rows', 'plan_rows', 'mastery'))
        assert actual == expected, (step, actual, expected)
        rows.append({'step': step, 'response': response, 'database': values})

    try:
        record('创建原题', {'questionId': qid}, (0, 0, 0, 5, 0))
        first = send(f'/learning/knowledge/{qid}')
        assert first['reused'] is False
        record('首次知识请求', {'reused': False}, (1, 0, 0, 5, 0))
        second = send(f'/learning/knowledge/{qid}')
        assert second['reused'] and second['id'] == first['id']
        record('再次知识请求', {'reused': True}, (1, 0, 0, 5, 0))
        path = f'/learning/practice/next/{qid}'
        original = send(path)
        assert original['source'] == 'original' and original['questionId'] == qid and original.get('variantId') is None
        record('获取未练原题', {'source': 'original', 'questionId': qid, 'variantId': None}, (1, 0, 0, 5, 0))
        send('/practice', {'questionId': qid, 'isCorrect': 0, 'userAnswer': '专项自评：答错'})
        record('原题答错', {'code': 0}, (1, 0, 1, 5, 0))
        generated = send(path)
        vid = generated['variantId']
        assert generated['source'] == 'generated' and vid
        record('首次补题', {'source': 'generated', 'variantId': vid}, (1, 3, 1, 5, 0))
        repeated = send(path)
        assert repeated['source'] == 'existing' and repeated['variantId'] == vid
        record('重复取题', {'source': 'existing', 'variantId': vid}, (1, 3, 1, 5, 0))
        variants = send(f'/variant/list?questionId={qid}', method='GET')
        assert len(variants) == 3
        for variant in variants:
            send('/practice', {'variantId': variant['id'], 'isCorrect': 0})
        record('三道变式全部提交', {'submitted': 3}, (1, 3, 4, 5, 0))
        more = send(path)
        assert more['source'] == 'generated' and more['variantId'] not in {v['id'] for v in variants}
        record('耗尽后继续', {'source': 'generated', 'variantId': more['variantId']}, (1, 6, 4, 5, 0))
        send('/practice', {'questionId': qid, 'isCorrect': 1})
        record('主动重做原题', {'code': 0}, (1, 6, 5, 5, 15))
        report = {'model': 'explicit Mock', 'question_id': qid, 'steps': rows, 'assertions_passed': True}
        (RUN / 'learning-cycle-trace.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
        print(f'10 readbacks passed, question={qid}, first variant={vid}, next batch={more["variantId"]}')
    finally:
        db.close()
        send(f'/question/{qid}', method='DELETE')


if __name__ == '__main__':
    main()
