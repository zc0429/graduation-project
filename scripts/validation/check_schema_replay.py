"""Exercise schema.sql, the additive migration and dev seeds on MySQL session-local tables.

The runtime schema is independently read by capture_consistency_schema.py. This
script shadows its names in separate sessions, without dropping or resetting it.
"""
import json
import re

from audit_support import ROOT, RUN, connect

SCHEMA = ROOT / 'server/src/main/resources/db'
DEMO_TABLES = ('user', 'subject', 'knowledge_point', 'announcement')


def statements(path):
    text = re.sub(r'^[ \t]*--.*$', '', path.read_text(encoding='utf-8'), flags=re.M)
    return [s.strip() for s in text.split(';') if s.strip()]


def create(cursor, statements):
    names = []
    for sql in statements:
        match = re.match(r'CREATE TABLE IF NOT EXISTS `(\w+)`', sql)
        if not match:
            raise ValueError('Expected a CREATE TABLE IF NOT EXISTS statement')
        names.append(match[1])
        cursor.execute(sql.replace('CREATE TABLE', 'CREATE TEMPORARY TABLE', 1))
    return names


def definitions(cursor, names):
    result = {}
    for name in names:
        cursor.execute(f'SHOW CREATE TABLE `{name}`')
        ddl = cursor.fetchone()['Create Table']
        if not ddl.startswith('CREATE TEMPORARY TABLE'):
            raise RuntimeError(f'{name} must be a temporary table')
        result[name] = re.sub(r' AUTO_INCREMENT=\d+', '', ddl)
    return result


def column_count(cursor, names):
    total = 0
    for name in names:
        cursor.execute(f'SHOW COLUMNS FROM `{name}`')
        total += len(cursor.fetchall())
    return total


def seed_counts(cursor, demo):
    for statement in demo:
        # Only run this repository's four unqualified seed inserts.
        match = re.match(r'INSERT IGNORE INTO `(\w+)`\s*\(', statement)
        if not statement.startswith('SET @seed_wrongbook_demo = ') and not (match and match[1] in DEMO_TABLES):
            raise ValueError('Unrecognized data.sql statement')
        cursor.execute(statement)
    counts = {}
    for table in DEMO_TABLES:
        cursor.execute(f'SELECT COUNT(*) AS n FROM `{table}`')
        counts[table] = cursor.fetchone()['n']
    return counts


def main():
    schema = statements(SCHEMA / 'schema.sql')
    migration = statements(SCHEMA / 'migrations/20261112-learning-content.sql')
    demo = statements(SCHEMA / 'data.sql')
    assert len(schema) == 11 and migration == schema[-1:]
    with connect() as db, db.cursor() as cursor:
        names = create(cursor, schema)
        fresh = definitions(cursor, names)
        assert len(fresh) == 11 and column_count(cursor, names) == 88
        if not set(DEMO_TABLES).issubset(fresh):
            raise RuntimeError('Missing temporary seed tables')
        seeded = seed_counts(cursor, demo)
        assert list(seeded.values()) == [3, 3, 14, 1]
        create(cursor, schema)
        assert seed_counts(cursor, demo) == seeded and definitions(cursor, names) == fresh
        cursor.execute("DELETE FROM knowledge_point WHERE id=14")
        cursor.execute("UPDATE subject SET name='数学（修订）' WHERE id=1")
        assert list(seed_counts(cursor, demo).values()) == [3, 3, 13, 1]
        cursor.execute('SELECT name FROM subject WHERE id=1')
        assert cursor.fetchone()['name'] == '数学（修订）'

    with connect() as db, db.cursor() as cursor:
        old = create(cursor, schema[:-1])
        if 'question' not in definitions(cursor, old):
            raise RuntimeError('Missing temporary question table')
        assert len(old) == 10 and column_count(cursor, old) == 80
        # Simulate a partial import. No account may inherit the stored question.
        cursor.execute("INSERT INTO question(user_id, subject_id, stem) VALUES(3,1,'已有原题')")
        create(cursor, migration)
        create(cursor, migration)
        assert definitions(cursor, names) == fresh
        cursor.execute("SELECT user_id,stem FROM question")
        assert cursor.fetchall() == [{'user_id': 3, 'stem': '已有原题'}]
        partial = seed_counts(cursor, demo)
        assert not any(partial.values()), f'Seeds must not grant demo access to existing data: {partial}'

    report = {
        'scope': 'MySQL temporary tables, session-local, no drop or reset of the runtime database',
        'fresh': {'tables': 11, 'columns': 88, 'seed_rows': seeded, 'replay_unchanged': True},
        'upgrade': {'before': [10, 80], 'migration_runs': 2, 'after': [11, 88],
                    'definitions_match_fresh': True, 'question_preserved': True},
        'removed_point_still_absent': True, 'renamed_subject_preserved': True,
        'seed_rows_for_partial_import': partial,
    }
    output = json.dumps(report, ensure_ascii=False, indent=2)
    (RUN / 'schema-replay.json').write_text(output + '\n', encoding='utf-8')
    print(output)


if __name__ == '__main__':
    main()
