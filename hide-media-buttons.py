#!/usr/bin/env python3
"""
حذف أزرار بطاقة الوسائط (إضافة @jofr/capacitor-media-session) مع إبقاء الجلسة والخدمة الأمامية تعملان،
فهما اللتان تُبقيان الصوت حيًّا في الخلفية. تبقى البطاقة بالعنوان فقط، بلا سابق/تشغيل/التالي/إيقاف.
"""
import glob, sys

files = glob.glob('node_modules/@jofr/capacitor-media-session/android/src/main/java/**/MediaSessionService.java', recursive=True)
if not files:
    print('::warning::MediaSessionService.java not found - media buttons NOT hidden')
    sys.exit(0)

EDITS = [
    ('notificationBuilder.addAction(notificationActions.get(actionName));',
     '/* buttons hidden */'),
    ('if (possibleCompactViewActions.contains(actionName) && compactNotificationActionIndicesIndex < 3) {',
     'if (false && possibleCompactViewActions.contains(actionName) && compactNotificationActionIndicesIndex < 3) {'),
    ('playbackStateBuilder.setActions(activePlaybackStateActions);',
     'playbackStateBuilder.setActions(0L);'),
]
for p in files:
    t = open(p, encoding='utf-8').read()
    for o, n in EDITS:
        c = t.count(o)
        if c != 1:
            print('::warning::pattern count=%d (expected 1): %s' % (c, o))
            continue
        t = t.replace(o, n)
        print('patched:', o[:60])
    open(p, 'w', encoding='utf-8').write(t)
