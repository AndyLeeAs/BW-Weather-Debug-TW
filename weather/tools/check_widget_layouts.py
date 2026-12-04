#!/usr/bin/env python3
"""桌面小工具（RemoteViews）只能用少數幾種元件；用到其他類別（例如一般的 View）
桌面會顯示「載入小工具時發生問題」。這支檢查在 CI 裡先擋下來。"""
import glob
import os
import re
import sys

ALLOWED = {
    "LinearLayout", "FrameLayout", "RelativeLayout", "GridLayout",
    "TextView", "ImageView", "Button", "ImageButton", "ProgressBar",
    "Chronometer", "TextClock", "AnalogClock", "ViewFlipper", "ViewStub",
    "ListView", "GridView", "StackView", "AdapterViewFlipper",
}

bad = []
for f in sorted(glob.glob(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src/main/res/layout*/widget_*.xml"))):
    for tag in re.findall(r"<([A-Za-z][A-Za-z0-9_.]*)[\s/>]", open(f, encoding="utf-8").read()):
        if tag not in ALLOWED:
            bad.append(f"{f}: <{tag}> 不能用在小工具")
if bad:
    print("\n".join(bad))
    sys.exit(1)
print("widget layouts OK")
