# -*- coding: utf-8 -*-
"""生成 keleserverlink 的 Modrinth 项目图标（512x512 PNG）。

设计：深色底 + 双向箭头（左绿=MC，右蓝=QQ），无文字（跨语言清晰）。
"""
from PIL import Image, ImageDraw

S = 512
SCALE = 4
W = S * SCALE
img = Image.new("RGBA", (W, W), (0, 0, 0, 0))
d = ImageDraw.Draw(img)

# 圆角深色底
bg = (26, 28, 40, 255)
r = int(W * 0.18)
d.rounded_rectangle([0, 0, W - 1, W - 1], radius=r, fill=bg)

# 内圈微亮
d.rounded_rectangle(
    [int(W * 0.045), int(W * 0.045), int(W * 0.955), int(W * 0.955)],
    radius=int(r * 0.88), outline=(52, 58, 82, 255), width=int(W * 0.012))

GREEN = (74, 201, 96, 255)     # MC 绿
BLUE = (26, 176, 240, 255)     # QQ 蓝
GREY = (120, 130, 160, 255)

cy = W // 2
bar = int(W * 0.075)           # 箭杆厚度
head_h = int(W * 0.24)         # 箭头高度
head_w = int(W * 0.20)         # 箭头宽度

# 上行：左 → 右（绿色）
y1 = cy - int(W * 0.135)
x_start = int(W * 0.16)
x_end = int(W * 0.80)
d.rounded_rectangle(
    [x_start, y1 - bar // 2, x_end - head_w, y1 + bar // 2],
    radius=bar // 2, fill=GREEN)
d.polygon(
    [(x_end - head_w, y1 - head_h // 2), (x_end, y1), (x_end - head_w, y1 + head_h // 2)],
    fill=GREEN)

# 下行：右 → 左（蓝色）
y2 = cy + int(W * 0.135)
d.rounded_rectangle(
    [x_start + head_w, y2 - bar // 2, x_end, y2 + bar // 2],
    radius=bar // 2, fill=BLUE)
d.polygon(
    [(x_start + head_w, y2 - head_h // 2), (x_start, y2), (x_start + head_w, y2 + head_h // 2)],
    fill=BLUE)

# 中间分隔点（两点，暗示"桥接"）
dot_r = int(W * 0.022)
for x in (int(W * 0.465), int(W * 0.535)):
    d.ellipse([x - dot_r, cy - dot_r, x + dot_r, cy + dot_r], fill=GREY)

img = img.resize((S, S), Image.LANCZOS)
out = r"F:\vibe coding工程\gugubot-qq-ws\modrinth_icon.png"
img.save(out, "PNG")
print("saved", out, img.size)
