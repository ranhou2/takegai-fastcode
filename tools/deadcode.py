#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""近似死代码扫描：类 / 方法 / 资源 / 字符串 / import。

不是编译器级分析，只做「全项目文本引用计数」，命中结果需要人工确认。
用法: python tools/deadcode.py [section]
"""
import os
import re
import sys
from collections import defaultdict

SRC = 'app/src'
JAVA_EXT = '.java'
XML_EXT = '.xml'


def walk(ext):
    for base, _, files in os.walk(SRC):
        for f in files:
            if f.endswith(ext):
                yield os.path.join(base, f)


JAVA_FILES = sorted(walk(JAVA_EXT))
XML_FILES = sorted(walk(XML_EXT))
ALL_TEXT = {}
for p in JAVA_FILES + XML_FILES:
    try:
        ALL_TEXT[p] = open(p, encoding='utf-8').read()
    except UnicodeDecodeError:
        ALL_TEXT[p] = open(p, encoding='utf-8', errors='ignore').read()

# 加上 build.gradle / manifest 之类的外部引用
EXTRA = []
for p in ('app/build.gradle', 'app/src/main/AndroidManifest.xml'):
    if os.path.exists(p):
        EXTRA.append(open(p, encoding='utf-8').read())


def occurrences(needle, exclude_path=None, word=True):
    """统计 needle 在除自己以外所有文件里的出现次数"""
    n = 0
    hits = []
    pat = re.compile(r'(?<![\w$])' + re.escape(needle) + r'(?![\w$])') if word else re.compile(re.escape(needle))
    for p, t in ALL_TEXT.items():
        if p == exclude_path:
            continue
        c = len(pat.findall(t))
        if c:
            n += c
            hits.append((p, c))
    for t in EXTRA:
        n += len(pat.findall(t))
    return n, hits


def section_classes():
    print('== 未被引用的类 ==')
    rows = []
    for p in JAVA_FILES:
        t = ALL_TEXT[p]
        name = os.path.basename(p)[:-5]
        if name in ('R', 'BuildConfig'):
            continue
        # 只统计顶层 class/interface/enum；abstract 也算（可能有子类）
        if not re.search(r'\b(class|interface|enum)\s+' + name + r'\b', t):
            continue
        n, hits = occurrences(name, exclude_path=p)
        if n == 0:
            kind = 'abstract' if re.search(r'abstract\s+class\s+' + name, t) else 'class'
            rows.append((name, kind, p))
    for name, kind, p in sorted(rows):
        print('  %-28s %-8s %s' % (name, kind, p))


def section_methods():
    print('== 未被调用的私有方法 ==')
    # 收集所有 java 里的方法名 -> 定义位置
    defs = defaultdict(list)
    for p in JAVA_FILES:
        lines = ALL_TEXT[p].split('\n')
        for i, line in enumerate(lines):
            m = re.search(r'^\s*(private|protected)\s+(?:static\s+)?(?:final\s+)?'
                          r'(?:synchronized\s+)?[\w<>\[\],.?\s]+?\s+(\w+)\s*\(', line)
            if not m:
                continue
            mod, name = m.group(1), m.group(2)
            if name in ('onCreate', 'onDestroy', 'onResume', 'onPause', 'toString',
                        'equals', 'hashCode', 'run', 'doFrame', 'call', 'onClick',
                        'describeContents', 'writeToParcel', 'values', 'valueOf'):
                continue
            defs[name].append((p, i + 1, mod))
    rows = []
    for name, places in defs.items():
        n, hits = occurrences(name)
        # 一次命中是定义自己
        if n <= len(places):
            for p, ln, mod in places:
                rows.append((name, mod, p, ln, n))
    for name, mod, p, ln, n in sorted(rows, key=lambda r: (r[2], r[3])):
        print('  %-30s %-9s %s:%d  引用 %d' % (name, mod, p, ln, n))


def section_strings():
    print('== 未被引用的字符串 ==')
    for p in XML_FILES:
        if '/res/values' not in p.replace(os.sep, '/'):
            continue
        if not p.endswith('strings.xml'):
            continue
        t = ALL_TEXT[p]
        for m in re.finditer(r'<string\s+name="([^"]+)"', t):
            name = m.group(1)
            n, hits = occurrences(name, word=False)
            # 排除定义行本身
            real = 0
            for hp, c in hits:
                real += c
            # 定义文件里的名字本身算 1
            if real <= 1:
                print('  %-34s %s' % (name, p))


def section_dimens():
    print('== 未被引用的 dimen ==')
    for p in XML_FILES:
        if not p.endswith('dimens.xml'):
            continue
        t = ALL_TEXT[p]
        for m in re.finditer(r'<dimen\s+name="([^"]+)"', t):
            name = m.group(1)
            n, hits = occurrences('@dimen/' + name, word=False)
            n2, _ = occurrences('R.dimen.' + name, word=False)
            if n + n2 == 0:
                print('  %-34s %s' % (name, p))


def section_colors():
    print('== 未被引用的 color ==')
    for p in XML_FILES:
        if not p.endswith('colors.xml'):
            continue
        t = ALL_TEXT[p]
        for m in re.finditer(r'<color\s+name="([^"]+)"', t):
            name = m.group(1)
            n, _ = occurrences('@color/' + name, word=False)
            n2, _ = occurrences('R.color.' + name, word=False)
            if n + n2 == 0:
                print('  %-34s %s' % (name, p))


def section_layouts():
    print('== 未被引用的 layout / drawable / anim ==')
    for p in XML_FILES:
        norm = p.replace(os.sep, '/')
        if '/res/layout/' in norm:
            kind, ref = 'layout', 'R.layout.'
        elif '/res/drawable/' in norm:
            kind, ref = 'drawable', 'R.drawable.'
        elif '/res/anim/' in norm:
            kind, ref = 'anim', 'R.anim.'
        elif '/res/menu/' in norm:
            kind, ref = 'menu', 'R.menu.'
        else:
            continue
        name = os.path.basename(p).split('.')[0]
        n1, _ = occurrences('@' + kind + '/' + name, word=False)
        n2, _ = occurrences(ref + name, word=False)
        # 布局可能被 include 的 @layout 引用 / inflate 名字
        if n1 + n2 == 0:
            print('  %-10s %-34s %s' % (kind, name, p))


def section_ids():
    print('== 布局里声明但无人引用的 @+id ==')
    declared = {}
    for p in XML_FILES:
        for m in re.finditer(r'android:id="@\+id/(\w+)"', ALL_TEXT[p]):
            declared.setdefault(m.group(1), []).append(p)
    for name, places in sorted(declared.items()):
        n1, _ = occurrences('R.id.' + name, word=False)
        n2, _ = occurrences('@id/' + name, word=False)
        # 同一个 id 被多处声明时，XML 内部 @id 引用会命中
        if n1 == 0 and n2 == 0:
            print('  %-30s %s' % (name, ', '.join(sorted(set(x.split('/res/')[-1] for x in places)))))


def section_imports():
    print('== 未使用的 import ==')
    for p in JAVA_FILES:
        t = ALL_TEXT[p]
        body = re.sub(r'^import .*$', '', t, flags=re.M)
        body_nc = re.sub(r'//.*', '', body)
        for m in re.finditer(r'^import\s+(static\s+)?([\w.]+);', t, re.M):
            fq = m.group(2)
            simple = fq.split('.')[-1]
            if simple == '*':
                continue
            if not re.search(r'(?<![\w$])' + re.escape(simple) + r'(?![\w$])', body_nc):
                print('  %-46s %s' % (fq, p))


SECTIONS = {
    'classes': section_classes,
    'methods': section_methods,
    'strings': section_strings,
    'dimens': section_dimens,
    'colors': section_colors,
    'res': section_layouts,
    'ids': section_ids,
    'imports': section_imports,
}

if __name__ == '__main__':
    want = sys.argv[1:] or list(SECTIONS)
    for k in want:
        if k in SECTIONS:
            SECTIONS[k]()
            print()
