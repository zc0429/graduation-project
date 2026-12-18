"""Set up, run and verify B06–B09 against the disposable E2E database and Vite."""
import json
import os
from secrets import token_hex
import subprocess
from urllib.parse import urlsplit
from urllib.request import urlopen

from audit_support import ROOT, RUN, call, connect


def main():
    base = os.environ.get('AUDIT_WEB', 'http://127.0.0.1:4175').rstrip('/')
    assert urlsplit(base).hostname in {'127.0.0.1', 'localhost', '::1'}
    with urlopen(base + '/api/health', timeout=10) as response:
        assert json.load(response)['code'] == 0
    suffix = token_hex(4)
    stem = '联调复习原题 ' + suffix
    _, session = call('/auth/login', 'POST', {'username': 'student', 'password': '123456'})
    token = session['data']['token']
    user = session['data']['user']['id']
    with connect() as db, db.cursor() as cursor:
        _, created = call('/question', 'POST', {'subjectId': 1, 'stem': stem}, token)
        qid = created['data']
        try:
            cursor.execute("""
                SELECT p.id FROM review_plan p JOIN question q ON q.id=p.question_id
                WHERE p.question_id=%s AND p.user_id=%s AND q.stem=%s AND p.review_stage=1
                """, (qid, user, stem))
            pid = cursor.fetchone()['id']
            cursor.execute('UPDATE review_plan SET plan_date=CURRENT_DATE WHERE id=%s', (pid,))
            fixture = {'questionId': qid, 'planId': pid, 'stem': stem, 'suffix': suffix}
            (RUN / 'browser-fixture.json').write_text(json.dumps(fixture, ensure_ascii=False))
            subprocess.run(['node', str(ROOT / 'scripts/validation/verify_consistency_browser.mjs')], check=True)
            path = RUN / 'browser-supplement.json'
            report = json.loads(path.read_text())
            assert report['allFourPassed'] and report['fixture'] == fixture
            ids = report['created']
            cursor.execute('SELECT code FROM subject WHERE id=%s', (ids['subjectId'],))
            assert cursor.fetchone()['code'] == 'AUDIT_UI_EDIT'
            cursor.execute('SELECT id FROM knowledge_point WHERE id IN (%s,%s)', (ids['chapterId'], ids['pointId']))
            assert not cursor.fetchall()
            cursor.execute('SELECT title FROM announcement WHERE id=%s', (ids['announcementId'],))
            assert cursor.fetchone()['title'] == '审计UI公告' + suffix
            cursor.execute('SELECT is_read FROM message WHERE id=%s AND user_id=%s', (ids['messageId'], user))
            assert cursor.fetchone()['is_read'] == 1
            cursor.execute("""
                SELECT q.mastery, p.status, p.finish_time IS NOT NULL AS has_finish_time,
                       (SELECT COUNT(*) FROM practice_record r WHERE r.question_id=q.id AND r.is_correct=1) AS attempts
                FROM question q JOIN review_plan p ON p.question_id=q.id WHERE q.id=%s AND p.id=%s
                """, (qid, pid))
            review = cursor.fetchone()
            assert review == {'mastery': 15, 'status': 1, 'has_finish_time': 1, 'attempts': 1}
            report['readback'] = {'review': review, 'is_read': 1, 'subject_code': 'AUDIT_UI_EDIT',
                                  'remaining_points': 0, 'announcement_title_matched': True}
            path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
            print('Database readbacks passed', ids, review)
        finally:
            call(f'/question/{qid}', 'DELETE', token=token)


if __name__ == '__main__':
    main()
