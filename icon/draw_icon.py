# -*- coding: utf-8 -*-
"""程序化绘制 Modrinth 图标：扁平几何风，非 AI 生成。"""
from PIL import Image, ImageDraw

S = 256
img = Image.new('RGBA', (S, S), (0, 0, 0, 0))
d = ImageDraw.Draw(img)

# 深色圆角背景 + 细边框
d.rounded_rectangle([8, 8, 248, 248], radius=52,
                    fill=(22, 24, 31, 255), outline=(64, 70, 88, 255), width=5)

def arrow(draw, y_center, x_from, x_to, color, right=True):
    """扁平几何箭头：矩形杆 + 三角头。"""
    h = 26                      # 杆厚
    head = 34                   # 三角头长
    y0, y1 = y_center - h // 2, y_center + h // 2
    if right:
        draw.rectangle([x_from, y0, x_to - head, y1], fill=color)
        draw.polygon([(x_to - head, y_center - h), (x_to, y_center),
                      (x_to - head, y_center + h)], fill=color)
    else:
        draw.rectangle([x_from + head, y0, x_to, y1], fill=color)
        draw.polygon([(x_from + head, y_center - h), (x_from, y_center),
                      (x_from + head, y_center + h)], fill=color)

# 绿色箭头 → （QQ → MC，上半）
arrow(d, 92, 44, 212, (87, 200, 105, 255), right=True)
# 蓝色箭头 ← （MC → QQ，下半）
arrow(d, 164, 44, 212, (66, 152, 220, 255), right=False)
# 中间两个小点（呼应原图构图）
for cx in (118, 138):
    d.ellipse([cx - 7, 123 - 7, cx + 7, 123 + 7], fill=(150, 156, 176, 255))

img.save(r'F:\vibe coding工程\gugubot-qq-ws\icon\icon_v2.png')
img.resize((128, 128), Image.LANCZOS).save(r'F:\vibe coding工程\gugubot-qq-ws\icon\icon_v2_128.png')
print('saved')
