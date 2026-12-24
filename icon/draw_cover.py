# -*- coding: utf-8 -*-
"""程序化绘制 MC百科封面（240x150）与大图标（128x128），非 AI 生成。

风格延续 icon_v2.png：深色底 + 扁平几何 + 双箭头 + 平台色块。
16:10 = 240x150（MC百科官方封面分辨率），另出一份 1280x800 高清版
让百科自动缩放时更清晰。

布局：标题区占上半（不与图形重叠），图形区占下半。
"""
from PIL import Image, ImageDraw, ImageFont
import os

OUT = r'F:\vibe coding工程\gugubot-qq-ws\icon'

# ---- 调色板（与 icon_v2 一致）----
BG = (22, 24, 31, 255)
BG2 = (28, 31, 40, 255)
BORDER = (64, 70, 88, 255)
WHITE = (238, 240, 246, 255)
GREY = (156, 162, 182, 255)
GREEN = (87, 200, 105, 255)      # → 方向
BLUE = (66, 152, 220, 255)       # ← 方向
QQ = (23, 190, 233, 255)         # QQ 品牌色
TG = (42, 171, 238, 255)         # Telegram 品牌色
DC = (88, 101, 242, 255)         # Discord 品牌色
MC = (106, 170, 100, 255)        # Minecraft 草绿


def arrow(draw, y, x0, x1, color, right=True, thick=14, head=18):
    """扁平几何箭头。"""
    if x1 - head < x0:
        head = max(1, x1 - x0)
    y0, y1 = y - thick // 2, y + thick // 2
    if right:
        draw.rectangle([x0, y0, max(x0, x1 - head), y1], fill=color)
        draw.polygon([(x1 - head, y - thick // 2 - 4), (x1, y),
                      (x1 - head, y + thick // 2 + 4)], fill=color)
    else:
        draw.rectangle([min(x1, x0 + head), y0, x1, y1], fill=color)
        draw.polygon([(x0 + head, y - thick // 2 - 4), (x0, y),
                      (x0 + head, y + thick // 2 + 4)], fill=color)


def load_font(size):
    """找一个能用的字体；找不到返回 None。"""
    names = ['msyhbd.ttc', 'msyh.ttc', 'simhei.ttf', 'arialbd.ttf', 'arial.ttf',
             'segoeui.ttf', 'DejaVuSans-Bold.ttf', 'DejaVuSans.ttf']
    for n in names:
        for base in [r'C:\Windows\Fonts', '/usr/share/fonts/truetype/dejavu']:
            p = os.path.join(base, n)
            if os.path.exists(p):
                try:
                    return ImageFont.truetype(p, size)
                except Exception:
                    pass
    return None


def draw_cover(W, H):
    """16:10 封面：上=标题，中=图形。"""
    img = Image.new('RGBA', (W, H), BG)
    d = ImageDraw.Draw(img)

    # 背景斜向条纹
    step = max(10, W // 18)
    for i in range(-H, W + H, step):
        d.polygon([(i, 0), (i + step // 2, 0), (i + step // 2 - H, H), (i - H, H)],
                  fill=BG2)

    # 外边框
    bw = max(2, W // 160)
    d.rectangle([bw // 2, bw // 2, W - 1 - bw // 2, H - 1 - bw // 2],
                outline=BORDER, width=bw)

    pad = max(8, W // 26)

    # ---------- 标题区（上半）----------
    f_big = load_font(max(11, int(H * 0.155)))
    f_small = load_font(max(8, int(H * 0.093)))
    if f_big:
        d.text((pad, int(H * 0.07)), "kele's ServerLink", font=f_big, fill=WHITE)
    if f_small:
        d.text((pad, int(H * 0.255)), "QQ / Telegram / Discord  <>  MC",
               font=f_small, fill=GREY)

    # ---------- 图形区（下半）----------
    gy = int(H * 0.44)          # 图形区顶
    gh = int(H * 0.50)          # 图形区高
    cy = gy + gh // 2

    # MC 方块（左）
    box = int(gh * 0.86)
    bx = pad
    by = cy - box // 2
    d.rounded_rectangle([bx, by, bx + box, by + box], radius=box // 6,
                        fill=(58, 68, 56, 255), outline=MC, width=max(2, box // 20))
    px = box // 9
    for r in range(3):
        for c in range(4):
            x0 = bx + box // 7 + c * px
            y0 = by + box // 4 + r * px
            d.rectangle([x0, y0, x0 + px - 2, y0 + px - 2],
                        fill=(120 + r * 14, 168 + r * 12, 112 + r * 10, 255))

    # 右侧三个平台（竖排）
    pw = int(gh * 0.62)
    ph = int(gh * 0.26)
    gap = int(gh * 0.06)
    px0 = W - pad - pw
    py = cy - (ph * 3 + gap * 2) // 2
    for color in (QQ, TG, DC):
        d.rounded_rectangle([px0, py, px0 + pw, py + ph], radius=ph // 3, fill=color)
        py += ph + gap

    # 中间双向箭头
    ax0 = bx + box + gap
    ax1 = px0 - gap
    if ax1 - ax0 > 8:
        arrow(d, cy - gh // 8, ax0, ax1, GREEN, right=True,
              thick=max(5, int(H * 0.045)), head=max(10, int(H * 0.085)))
        arrow(d, cy + gh // 8, ax0, ax1, BLUE, right=False,
              thick=max(5, int(H * 0.045)), head=max(10, int(H * 0.085)))
        mx = (ax0 + ax1) // 2
        for cx in (mx - 3, mx + 3):
            d.ellipse([cx - 2, cy - 2, cx + 2, cy + 2], fill=GREY)
    return img


def draw_icon(S):
    """正方形大图标：上=MC 方块，中=箭头，下=平台横条。"""
    img = Image.new('RGBA', (S, S), BG)
    d = ImageDraw.Draw(img)
    bw = max(2, S // 64)
    d.rounded_rectangle([bw, bw, S - 1 - bw, S - 1 - bw], radius=S // 8,
                        outline=BORDER, width=bw)

    pad = S // 10
    # 上：MC 方块
    box = S // 3
    bx = (S - box) // 2
    by = pad
    d.rounded_rectangle([bx, by, bx + box, by + box], radius=box // 6,
                        fill=(58, 68, 56, 255), outline=MC, width=max(2, box // 22))
    px = box // 9
    for r in range(3):
        for c in range(4):
            x0 = bx + box // 7 + c * px
            y0 = by + box // 4 + r * px
            d.rectangle([x0, y0, x0 + px - 2, y0 + px - 2],
                        fill=(120 + r * 14, 168 + r * 12, 112 + r * 10, 255))

    # 中：双向箭头
    ay = by + box + S // 12
    aw = S // 3
    ax0 = (S - aw) // 2
    arrow(d, ay - S // 20, ax0, ax0 + aw, GREEN, right=True,
          thick=max(4, S // 28), head=max(8, S // 15))
    arrow(d, ay + S // 20, ax0, ax0 + aw, BLUE, right=False,
          thick=max(4, S // 28), head=max(8, S // 15))

    # 下：三个平台横条
    byy = ay + S // 7
    bw2 = S // 4
    bh = S // 15
    total = bw2 * 3 + S // 40 * 2
    x = (S - total) // 2
    for color in (QQ, TG, DC):
        d.rounded_rectangle([x, byy, x + bw2, byy + bh], radius=bh // 3, fill=color)
        x += bw2 + S // 40
    return img


def main():
    c = draw_cover(240, 150)
    c.save(f'{OUT}\\mcmod_cover_240x150.png')
    c.resize((1280, 800), Image.LANCZOS).save(f'{OUT}\\mcmod_cover_hd.png')

    icon = draw_icon(128)
    icon.save(f'{OUT}\\mcmod_icon_128.png')
    icon.resize((256, 256), Image.LANCZOS).save(f'{OUT}\\mcmod_icon_256.png')
    print('saved cover 240x150 / hd 1280x800 / icon 128+256')


if __name__ == '__main__':
    main()
