"""Read-only checks for the current thesis, database and both clients. Requires Python 3.10+."""
import argparse
from collections import Counter, defaultdict
import json
import re
import sys
from textwrap import dedent

from audit_support import JAVA, ROOT, controllers

sys.path.insert(0, str(ROOT / 'scripts/documents'))
from validate_thesis_references import validate as references  # noqa: E402

PAPER = ROOT / 'docs/thesis/毕业论文.md'
WEB = ROOT / 'web/src'
MOBILE = ROOT / 'mobile/src'
SQL = ROOT / 'server/src/main/resources'
TEXT = PAPER.read_text(encoding='utf-8')
FENCE = re.compile(r'^```\w*\n(.*?)\n```$', re.M | re.S)


def equal(actual, expected, label):
    if actual != expected:
        raise ValueError(f'{label}\n  actual = {actual}\n  expected = {expected}')


def table(number):
    match = re.search(r'^\*\*表 ' + re.escape(number) + r'　(.+?)\*\*\n\n((?:\|.*\|\n)+)', TEXT, re.M)
    if not match:
        raise ValueError(f'表 {number} 缺失或格式错误')
    rows = [[s.strip() for s in row[1:-1].split('|')] for row in match[2].splitlines()]
    for row in rows[1:]:
        equal(len(row), len(rows[0]), f'表 {number} 列数 {row}')
    return match[1], rows[2:], TEXT[match.end():].lstrip().splitlines()[0]


def structure():
    prose = FENCE.sub('', TEXT)
    equal(re.findall(r'^## (\d+) ', prose, re.M), list('123456789'), '章节')
    figures = re.findall(r'^!\[.*?\]\((.+?)\)\s+\*\*图 (\d+\.\d+)', prose, re.M)
    for path, number in figures:
        if not (PAPER.parent / path).is_file():
            raise ValueError(f'图 {number} 找不到 {path}')
    for kind, count in [('图', 38), ('表', 30)]:
        labels = re.findall(r'^\*\*' + kind + r' ([A-B\d]+\.\d+)　.+\*\*$', prose, re.M)
        equal(len(labels), count, kind + '数量')
        if kind == '图':
            equal([n for _, n in figures], labels, '图与图题')
        else:
            for n in labels:
                table(n)
        last = Counter()
        for n in labels:
            chapter, seq = n.split('.')
            last[chapter] += 1
            equal(int(seq), last[chapter], kind + '序号 ' + n)
        referenced = set(re.findall(kind + r'\s*([A-B\d]+\.\d+)', prose))
        equal(referenced - set(labels), set(), kind + '悬空引用')
    for num in ['3.1', '8.7']:
        equal([row[0].split()[0] for row in table(num)[1]], [f'FR{i:02d}' for i in range(1, 15)], num)
    body = prose.split('## 摘　要')[1].split('## 参考文献')[0]
    equal(re.findall(r'20\d\d[-/年]\d{1,2}[-/月]\d{1,2}|(?<![\d.])\d{1,2}:\d{2}(?!\d)', body), [], '具体日期或时刻')
    return {'chapters': 9, 'figures': len(figures), 'tables': 30, 'FRs': 14}


def excerpts():
    entries = table('A.2')[1]
    examples = list(FENCE.finditer(TEXT))
    equal(len(entries), 26, '附录代码索引')
    equal(len(examples), len(entries), '代码段数')
    count = 0
    for (section, title, filename, lines), example in zip(entries, examples):
        prefix, _, rest = filename.partition('/')
        base = {'前端': WEB, 'SQL': SQL / 'mapper', 'mobile': ROOT / 'mobile'}.get(prefix)
        path = base / rest if base else JAVA / filename
        start, end = map(int, lines.split('—'))
        text = path.read_text(encoding='utf-8').splitlines()
        if not 1 <= start <= end <= len(text):
            raise ValueError(f'{filename} 无效行号 {lines}')
        heading = re.findall(r'^#{3,4} (7[\d.]+) ', TEXT[:example.start()], re.M)[-1]
        equal(heading, section, title)
        snippet = [s for s in example[1].splitlines() if s not in ('……以上部分代码省略……', '……以下部分代码省略……')]
        equal(dedent('\n'.join(snippet)), dedent('\n'.join(text[start-1:end])), f'{section} {title} {filename} {lines}')
        count += end - start + 1
    return {'excerpts': len(examples), 'source_lines': count}


def schema():
    # The schema uses one column or key per line. Compare even fields with identical
    # names in separate tables, preserving the key column order.
    types = {'BIGINT': 'Long', 'INT': 'Integer', 'TINYINT': 'Integer', 'TEXT': 'String',
             'VARCHAR': 'String', 'CHAR': 'String', 'DATETIME': 'LocalDateTime', 'DATE': 'LocalDate'}
    ddl = (SQL / 'db/schema.sql').read_text(encoding='utf-8')
    definitions = dict(re.findall(r'CREATE TABLE IF NOT EXISTS `(\w+)` \((.*?)\) ENGINE', ddl, re.S))
    entities = {}
    for path in (JAVA / 'entity').glob('*.java'):
        code = path.read_text(encoding='utf-8')
        name = re.search(r'@TableName\("(\w+)"\)', code)[1]
        mapper = (JAVA / f'mapper/{path.stem}Mapper.java').read_text(encoding='utf-8')
        if f'extends BaseMapper<{path.stem}>' not in mapper or '@TableId(type = IdType.AUTO)' not in code:
            raise ValueError(f'{name} 主键或 Mapper 映射异常')
        fields = {}
        for annotation, typ, key in re.findall(r'(@TableField\([^\n]*\)\s*)?private (\w+) (\w+);', code):
            if re.search(r'exist\s*=\s*false', annotation):
                continue
            alias = re.search(r'"`?(\w+)`?"', annotation)
            column = alias[1] if alias else re.sub(r'(?<!^)[A-Z]', lambda m: '_' + m[0].lower(), key)
            fields[column] = typ
        entities[name] = fields
    names = {row[0].split()[-1]: row[2] for row in table('6.1')[1]}
    equal(set(names), set(definitions), '表 6.1 与建表脚本')
    equal(set(entities), set(definitions), '实体与建表脚本')
    numbers = ['6.2', '6.3', '6.4', '6.5'] + [f'B.{i}' for i in range(1, 8)]
    columns = keys = 0
    seen = set()
    for number in numbers:
        title, rows, indexes = table(number)
        name = re.search(r'（(\w+)）', title)[1]
        seen.add(name)
        body = definitions[name]
        expected, fields, secondary = [], {}, []
        for line in body.splitlines():
            line = ' '.join(line.strip().rstrip(',').split(' COMMENT ')[0].split())
            if not line:
                continue
            if re.match(r'(?:PRIMARY |UNIQUE )?KEY ', line):
                keys += 1
                if line != 'PRIMARY KEY (id)':
                    secondary.append(line)
                continue
            column, typ, constraint = line.split(' ', 2)
            column = column.strip('`')
            fields[column] = types[typ.partition('(')[0]]
            if column == 'id':
                constraint = 'PRIMARY KEY ' + constraint
            if re.search(rf'UNIQUE KEY \w+ \({column}\)', body):
                constraint += ' UNIQUE'
            expected.append([column, typ, constraint])
        equal([row[:3] for row in rows], expected, f'表 {number} {name} 字段与约束')
        equal(re.findall(r'`([^`]+)`', indexes), secondary, name + ' 索引')
        equal(names[name], 'id / ' + ('、'.join(key for key in fields if key.endswith('_id')) or '无'), name + ' 主键及逻辑外键')
        equal(entities[name], fields, name + ' Java 类型映射')
        columns += len(expected)
    equal(seen, set(definitions), '明细表')
    equal((len(definitions), columns, keys), (11, 88, 20), '表、字段及索引总数')
    return {'tables': len(definitions), 'columns': columns, 'indexes': keys, 'entity_mappers': len(entities)}


def endpoint(verb, path):
    return verb.upper(), re.sub(r'\$?\{[^}]+\}', '{}', path)


def web_calls():
    usage = '\n'.join(p.read_text(encoding='utf-8') for p in WEB.rglob('*')
                      if p.suffix in ('.ts', '.vue') and p.parent != WEB / 'api')
    calls = []
    for file in (WEB / 'api').glob('*.ts'):
        code = file.read_text(encoding='utf-8')
        for api, group in re.findall(r'export const (\w+Api) = \{(.*?)\n\}', code, re.S):
            for method, block in re.findall(r'^  (\w+): (.*?)(?=^  \w+: |\Z)', group, re.M | re.S):
                request = re.search(r"request\.(get|put|post|delete)<[^\n]*?>\(\s*['`]([^`']+)", block)
                if request:
                    calls.append(endpoint(request[1], '/api' + request[2]))
                elif 'requestAuthenticatedFile' in block:
                    path = re.search(r'return `(/api/[^$]+)\$', code)[1]
                    calls.append(('GET', path))
                else:
                    continue
                if not re.search(rf'\b{api}\.{method}\b', usage):
                    raise ValueError(f'PC 端缺少调用 {api}.{method}')
    return calls


def mobile_calls(built):
    names = {'home': '首页', 'questions': '列表', 'review': '复习', 'profile': '我的', 'login': '登录',
             'create': '录入', 'detail': '详情', 'practice': '作答', 'knowledge': '知识学习'}
    routes = json.loads((MOBILE / 'pages.json').read_text(encoding='utf-8'))
    pages = [p['path'] for p in routes['pages']]
    equal(sorted(pages), sorted(f'pages/{p}/index' for p in names), '小程序页面')
    tabs = routes['tabBar']['list']
    equal([t['pagePath'] for t in tabs], [f'pages/{p}/index' for p in ('home', 'questions', 'review', 'profile')], '底部导航')
    if built:
        output = ROOT / 'mobile/dist/build/mp-weixin'
        manifest = json.loads((output / 'app.json').read_text(encoding='utf-8'))
        equal(manifest['pages'], pages, '编译产物页面')
        equal(manifest['tabBar']['list'], tabs, '编译产物底部导航')
        for page in pages:
            suffixes = ['js', 'wxml', 'json']
            if '<style' in (MOBILE / f'{page}.vue').read_text(encoding='utf-8'):
                suffixes.append('wxss')
            for ext in suffixes:
                if not (output / f'{page}.{ext}').is_file():
                    raise ValueError(f'编译产物缺少 {page}.{ext}')
    usage = defaultdict(set)
    api = (MOBILE / 'api/student.js').read_text(encoding='utf-8')
    functions = {}
    for entry in re.split(r'(?m)^export ', api)[1:]:
        fn = re.match(r'(?:const|async function) (\w+)', entry)[1]
        url = re.search(r"request\(['`]([^`']+)", entry)[1]
        method = re.search(r"method: '(\w+)'", entry)
        functions[fn] = endpoint(method[1] if method else 'GET', '/api' + url)
    panel = (MOBILE / 'components/AnalysisPanel.vue').read_text(encoding='utf-8')
    for page in pages:
        code = (MOBILE / f'{page}.vue').read_text(encoding='utf-8')
        for fn, key in functions.items():
            source = code
            if '<AnalysisPanel ' in code and (fn != 'startAnalysis' or 'allow-start' in code):
                source += panel
            if re.search(rf'\b{fn}\s*\(|\buseLoad\(\s*{fn}\s*\)', source):
                usage[key].add(names[page.split('/')[1]])
    equal(len(functions), 15, '小程序封装接口')
    return dict(usage)


def api(built):
    roles = {'学生': 'student', '登录用户': 'authenticated', '公开': 'public', '管理员': 'admin', '教师': 'teacher'}
    backend = controllers()
    documented, pages = {}, {}
    for clients, method, url, title in table('6.7')[1]:
        allowed = re.search(r'（([^（）]+)）$', title)[1].split('、')
        documented[(method, url)] = sorted(roles[role] for role in allowed)
        if clients != '—':
            pages[endpoint(method, url)] = set(clients.split('、'))
    equal((len(backend), len(table('6.7')[1]), len(documented)), (39, 39, 39), '控制器和表 6.7')
    for row in backend:
        key = row['method'], row['path']
        equal(documented.get(key), sorted(row['roles']), str(key))
    calls = web_calls()
    expected = [endpoint(*key) for key in documented if key != ('GET', '/api/health')]
    equal(sorted(calls), sorted(expected), 'PC 端接口')
    mobile = mobile_calls(built)
    equal(mobile, pages, '小程序接口与页面')
    trace = {url for row in table('8.7')[1] for url in row[2].split('、')}
    equal(trace, {key[1].removeprefix('/api') for key in documented if key[1] != '/api/health'}, '表 8.7 业务路径')
    return {'mappings': len(documented), 'public': sum(e['roles'] == ['public'] for e in backend),
            'pc': len(calls), 'mobile': len(mobile), 'pages': 9, 'tabs': 4, 'compiled_manifest_checked': built}


if __name__ == '__main__':
    if not __debug__:
        raise SystemExit('请移除 -O，参考文献检查使用 assert。')
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--built-mobile', action='store_true', help='同时核对已编译的小程序产物')
    args = parser.parse_args()
    print(json.dumps({'thesis': structure(), 'code': excerpts(), 'database': schema(),
                      'api': api(args.built_mobile), 'references': references()}, ensure_ascii=False, indent=2))
