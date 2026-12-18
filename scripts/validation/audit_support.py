"""Shared paths, local database settings and controller inventory for graduation checks."""
import json
import os
from pathlib import Path
import re
from urllib.parse import urlsplit
from urllib.request import Request, urlopen
from urllib.error import HTTPError

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'server/src/main/java/com/example/wrongbook'
RUN = Path(os.environ.get('AUDIT_OUTPUT', ROOT / '.local/graduation-audit'))
BASE = os.environ.get('AUDIT_API', 'http://127.0.0.1:8080/api').rstrip('/')
DATABASE = os.environ.get('AUDIT_DB_NAME', 'wrongbook_e2e')


def controllers():
    config = (JAVA / 'config/WebConfig.java').read_text(encoding='utf-8')
    public = set(re.findall(r'"(/api/[^"]+)"', re.search(r'\.excludePathPatterns\((.*?)\)', config, re.S)[1]))
    endpoints = []
    for path in sorted((JAVA / 'controller').glob('*.java')):
        text = path.read_text(encoding='utf-8')
        head, body = text.split('public class', 1)
        prefix = re.search(r'@RequestMapping\("([^"]+)"\)', head)[1]
        for mapping in re.finditer(r'@(Get|Post|Put|Delete)Mapping(?:\("([^"]*)"\))?\s*(.*?)\bpublic\s+', body, re.S):
            verb, suffix, annotations = mapping.groups()
            url = prefix + (suffix or '')
            roles = re.search(r'@RequireRole\(([^)]+)\)', annotations + '\n' + head)
            allowed = re.findall(r'"(\w+)"', roles[1]) if roles else ['authenticated']
            endpoints.append({
                'method': verb.upper(), 'path': url, 'roles': ['public'] if url in public else allowed,
                'source': path.relative_to(ROOT).as_posix(),
                'line': text[:len(text) - len(body) + mapping.start()].count('\n') + 1,
            })
    return endpoints


def call(path, method='GET', data=None, token=None):
    if urlsplit(BASE).hostname not in {'localhost', '127.0.0.1', '::1'}:
        raise ValueError('回归脚本只向本地隔离环境发送请求')
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    request = Request(BASE + path, json.dumps(data).encode() if data is not None else None,
                      headers, method=method)
    try:
        with urlopen(request, timeout=30) as response:
            return response.status, json.load(response)
    except HTTPError as error:
        return error.code, json.loads(error.read())


def connect(*, as_dict=True):
    import pymysql

    if DATABASE not in {'wrongbook_browser', 'wrongbook_e2e'}:
        raise ValueError('只允许使用独立的 wrongbook_e2e 或 wrongbook_browser 联调库')
    RUN.mkdir(parents=True, exist_ok=True)
    return pymysql.connect(
        host='127.0.0.1', port=int(os.environ.get('AUDIT_DB_PORT', '3307')),
        user=os.environ['DB_USERNAME'], password=os.environ['DB_PASSWORD'], database=DATABASE,
        charset='utf8mb4', autocommit=True, init_command="SET time_zone = '+08:00'",
        cursorclass=pymysql.cursors.DictCursor if as_dict else pymysql.cursors.Cursor,
    )
