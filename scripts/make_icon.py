#!/usr/bin/env python3
# -*- coding: utf-8 -*-
# 画解压器 App 图标：蓝绿渐变圆角方形 + 打开的拉链盒 + 飞出的文件/视频
from PIL import Image, ImageDraw
import math

S = 1024
img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
d = ImageDraw.Draw(img)

# ---- 圆角渐变背景 ----
r = 224
mask = Image.new("L", (S, S), 0)
md = ImageDraw.Draw(mask)
md.rounded_rectangle([0, 0, S - 1, S - 1], radius=r, fill=255)

grad = Image.new("RGB", (S, S))
gd = ImageDraw.Draw(grad)
top = (45, 212, 191)     # 青绿
bot = (14, 165, 233)     # 蓝
for y in range(S):
    t = y / (S - 1)
    c = tuple(int(top[i] * (1 - t) + bot[i] * t) for i in range(3))
    gd.line([(0, y), (S, y)], fill=c)

img.paste(grad, (0, 0), mask)
d = ImageDraw.Draw(img)

# ---- 柔和内高光 ----
hi = Image.new("RGBA", (S, S), (0, 0, 0, 0))
hd = ImageDraw.Draw(hi)
hd.ellipse([-120, -260, 700, 380], fill=(255, 255, 255, 40))
img = Image.alpha_composite(img, hi)
d = ImageDraw.Draw(img)

white = (255, 255, 255, 255)
soft = (255, 255, 255, 225)

# 中心
cx = S / 2

# ---- 盒盖（掀开的盖子，斜置） ----
# 用多边形画一个向后掀起的盖子
lid = [
    (268, 438), (756, 438), (700, 330), (322, 330)
]
d.polygon(lid, fill=(255, 255, 255, 235))
# 盖子上的拉链轨迹
d.line([(300, 392), (724, 392)], fill=(13, 148, 182, 255), width=10)

# ---- 盒子主体（梯形，前窄下宽） ----
box = [
    (250, 470), (774, 470), (716, 742), (308, 742)
]
d.polygon(box, fill=(255, 255, 255, 255))
# 盒子正面加一点淡色分面
d.polygon([(250, 470), (774, 470), (760, 520), (264, 520)], fill=(214, 245, 240, 255))

# ---- 拉链齿（盒子顶部一条） ----
for i in range(18):
    x = 280 + i * 27
    d.rounded_rectangle([x, 452, x + 13, 470], radius=3, fill=(11, 135, 168, 255))

# ---- 拉链头 ----
d.rounded_rectangle([610, 442, 656, 486], radius=10, fill=(244, 178, 66, 255))
d.ellipse([624, 456, 642, 474], fill=(255, 255, 255, 255))

# ---- 飞出的文档 1（左，带折角） ----
def doc(x, y, w, h, scale=1.0):
    fold = int(38 * scale)
    pts = [(x, y), (x + w - fold, y), (x + w, y + fold), (x + w, y + h), (x, y + h)]
    d.polygon(pts, fill=(255, 255, 255, 250))
    d.polygon([(x + w - fold, y), (x + w, y + fold), (x + w - fold, y + fold)],
              fill=(190, 232, 226, 255))
    # 文本线
    for k in range(3):
        yy = y + fold + 18 + k * 20
        d.rounded_rectangle([x + 16, yy, x + w - 20, yy + 8], radius=4,
                            fill=(150, 200, 205, 255))

doc(300, 150, 150, 190, 1.0)
# 文档 2（右，视频播放）
doc(560, 120, 150, 190, 1.0)
# 视频播放三角
d.polygon([(606, 205), (606, 265), (662, 235)], fill=(14, 165, 233, 255))

# ---- 飞出的小文件（右下） ----
doc(640, 300, 110, 140, 0.75)

# ---- 动感小圆点 ----
for (x, y, rr) in [(226, 250, 12), (760, 210, 10), (820, 380, 14), (200, 400, 9)]:
    d.ellipse([x - rr, y - rr, x + rr, y + rr], fill=(255, 255, 255, 150))

# 保存（缩到 512 用于图标，同时留 1024 原图）
icon = img.convert("RGB").resize((512, 512), Image.LANCZOS)
icon.save("/sdcard/Download/DSH-Go/unzip-icon.png")
img.convert("RGB").save("/sdcard/Download/DSH-Go/unzip-icon-1024.png")
print("OK", icon.size)
