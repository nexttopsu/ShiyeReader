#!/usr/bin/env python3
"""从项目根目录的 ic_launcher-source.png 生成 Android 自适应图标素材。

源图是「米白圆角卡片 + 绿纸 + 珊瑚折角 + 长投影」的 1024 方图。
关键是把米白卡片当背景抠掉、留住投影，而且要按自适应图标的安全区重新居中缩放。

抠图不能按「离某色多远」来算：卡片自带一层很淡的渐变和长投影，
拿边缘取色当背景会把内圈的亮部当成前景，抠出一个方框来。
这里改成按 HSV 分离——饱和的（绿纸、珊瑚折角）算前景，
中性但明显偏暗的（投影）也留下，中性且亮的（卡片）才算背景。

用法：python tools/make_icon.py
"""

import os

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "ic_launcher-source.png")
RES = os.path.join(ROOT, "app", "src", "main", "res")
OUT_PREVIEW = os.path.join(ROOT, "tmpfiles", "icons")

# 108dp 视口在 xxxhdpi(4x) 下是 432px；这里取 8x 共 864px，
# 保证启动画面把图放大到 288dp 时仍然不糊。
CANVAS = 864
UNITS = 108.0
# 图案外接框（正方形化后的较长边）占 108 视口里的单位数。
# 50 → 半边长 25，四角到圆心 sqrt(2)*25=35.4 < 安全圆半径 36，圆形遮罩切不到。
TARGET_BOX = 50.0

# 卡片裁切时再往内缩一点，避开卡片自身的描边和外投影
CARD_INSET = 0.025

# 是否保留源图的 45° 长投影。默认关：圆形遮罩下它会被切边、48dp 下像污渍。
KEEP_SHADOW = False


def card_crop(img: Image.Image) -> Image.Image:
    a = np.asarray(img.convert("RGB")).astype(np.int16)
    diff = np.abs(a - 255).max(axis=2)
    ys, xs = np.where(diff > 6)
    x0, y0, x1, y1 = xs.min(), ys.min(), xs.max() + 1, ys.max() + 1
    dx = int((x1 - x0) * CARD_INSET)
    dy = int((y1 - y0) * CARD_INSET)
    return img.convert("RGB").crop((x0 + dx, y0 + dy, x1 - dx, y1 - dy))


def hsv_of(rgb: np.ndarray):
    a = rgb.astype(np.float32) / 255.0
    mx = a.max(axis=2)
    mn = a.min(axis=2)
    v = mx
    s = np.where(mx > 1e-6, (mx - mn) / np.maximum(mx, 1e-6), 0.0)
    return s, v


def build_layers(card: Image.Image):
    rgb = np.asarray(card)
    s, v = hsv_of(rgb)

    # 饱和平滑过渡：S 0.15→0、0.23→1。图案边缘靠它，必须保持锐利。
    a_sat = np.clip((s - 0.15) / 0.08, 0.0, 1.0)

    # 投影通道：源图的长投影是一层很淡的斜向渐变，局部有噪点，
    # 直接按 V 阈值会抠出一片麻点，所以先对亮度做高斯平滑再求 alpha。
    v_img = Image.fromarray(np.clip(v * 255.0, 0, 255).astype(np.uint8), "L")
    v_smooth = np.asarray(v_img.filter(ImageFilter.GaussianBlur(6))).astype(np.float32) / 255.0
    a_dark = np.clip((0.885 - v_smooth) / 0.06, 0.0, 1.0)
    # 投影不该盖住图案本身的锐边
    a_dark = a_dark * (1.0 - a_sat)
    # 源图的 45° 长投影只适合原图那种「卡片」构图：进了圆形遮罩会被切成一条毛边斜带，
    # 48dp 下更像污渍，所以默认丢掉，只留图案本体。
    if not KEEP_SHADOW:
        a_dark = np.zeros_like(a_sat)

    # 图案边缘的过渡带里混着投影的弱饱和像素，会长出几粒孤立的杂点。
    # 用「强饱和像素当种子、再往邻域长几像素」当门槛，把远处的杂点关掉。
    seed = Image.fromarray(((s > 0.30) * 255).astype(np.uint8), "L")
    gate = np.asarray(seed.filter(ImageFilter.MaxFilter(9))).astype(np.float32) / 255.0
    a_dark = a_dark * gate

    alpha = np.maximum(a_sat, a_dark)

    # 卡片底色取「中性且亮」的像素中位数
    neutral_bright = (s < 0.10) & (v > 0.89)
    bg = np.median(rgb[neutral_bright], axis=0).astype(np.float32)

    # 反解前景真色，避免半透明边缘泛米白
    a3 = np.maximum(alpha, 1e-3)[..., None]
    fg = bg.reshape(1, 1, 3) + (rgb.astype(np.float32) - bg.reshape(1, 1, 3)) / a3
    fg = np.clip(fg, 0, 255)

    premul = np.dstack([fg, alpha * 255.0]).astype(np.uint8)
    art = Image.fromarray(premul, "RGBA")

    # 外接框按成品 alpha 量，保证居中是真的居中
    ys, xs = np.where(alpha > 0.25)
    bbox = (int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1)
    art_mask = alpha > 0.5
    return art, art_mask, bbox, bg


def compose(art: Image.Image, bbox, canvas_size: int = CANVAS):
    w, h = art.size
    x0, y0, x1, y1 = bbox
    target_px = TARGET_BOX / UNITS * canvas_size
    scale = target_px / max(x1 - x0, y1 - y0)

    scaled = art.resize((max(1, round(w * scale)), max(1, round(h * scale))), Image.LANCZOS)
    acx = (x0 + x1) / 2.0 * scale
    acy = (y0 + y1) / 2.0 * scale
    ox = round(canvas_size / 2.0 - acx)
    oy = round(canvas_size / 2.0 - acy)

    canvas = Image.new("RGBA", (canvas_size, canvas_size), (0, 0, 0, 0))
    canvas.paste(scaled, (ox, oy), scaled)
    return canvas


def silhouette(art_mask: np.ndarray, bbox, canvas_size: int = CANVAS):
    """主题图标：只保留图案本体（去掉投影），填黑。"""
    m = Image.fromarray((art_mask * 255).astype(np.uint8), "L")
    rgba = Image.new("RGBA", m.size, (0, 0, 0, 0))
    rgba.putalpha(m)
    return compose(rgba, bbox, canvas_size)


def lighten(img: Image.Image, amount: float = 0.40) -> Image.Image:
    """夜间启动用的提亮版：深绿纸压在近黑底上会糊，往白里调一档再交给系统。"""
    a = np.asarray(img).astype(np.float32)
    rgb = a[..., :3] * (1.0 - amount) + 235.0 * amount
    a[..., :3] = np.clip(rgb, 0, 255)
    return Image.fromarray(a.astype(np.uint8), "RGBA")


def main():
    if not os.path.exists(SRC):
        raise SystemExit(f"找不到源图：{SRC}")

    card = card_crop(Image.open(SRC))
    art, art_mask, bbox, bg = build_layers(card)
    print("卡片裁切后", card.size, "底色", tuple(int(v) for v in bg), "图案外接框", bbox)

    fg = compose(art, bbox)
    mono = silhouette(art_mask, bbox)

    nodpi = os.path.join(RES, "drawable-nodpi")
    os.makedirs(nodpi, exist_ok=True)
    fg.save(os.path.join(nodpi, "ic_launcher_foreground.png"))
    mono.save(os.path.join(nodpi, "ic_launcher_monochrome.png"))
    print("前景层 / 主题层 →", nodpi, fg.size)

    # 启动画面单独一份，这样夜间可以换成提亮版：
    # 直接用 drawable-night 覆盖 ic_launcher_foreground 会连桌面图标一起改掉。
    day_dir = os.path.join(RES, "drawable")
    night_dir = os.path.join(RES, "drawable-night")
    os.makedirs(night_dir, exist_ok=True)
    fg.save(os.path.join(day_dir, "ic_splash_logo.png"))
    lighten(fg).save(os.path.join(night_dir, "ic_splash_logo.png"))
    print("启动画面 → drawable/ 与 drawable-night/ic_splash_logo.png")

    os.makedirs(OUT_PREVIEW, exist_ok=True)
    bg_color = tuple(int(v) for v in bg) + (255,)
    flat = Image.new("RGBA", (CANVAS, CANVAS), bg_color)
    flat.alpha_composite(fg)
    flat.resize((512, 512), Image.LANCZOS).save(os.path.join(OUT_PREVIEW, "preview-square.png"))

    mask = Image.new("L", (CANVAS, CANVAS), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, CANVAS - 1, CANVAS - 1), fill=255)
    circle = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    circle.paste(flat, (0, 0), mask)
    circle.resize((512, 512), Image.LANCZOS).save(os.path.join(OUT_PREVIEW, "preview-circle.png"))
    flat.resize((192, 192), Image.LANCZOS).save(os.path.join(OUT_PREVIEW, "preview-48dp.png"))

    mono_small = Image.new("RGBA", (CANVAS, CANVAS), (255, 255, 255, 255))
    mono_black = Image.new("RGBA", (CANVAS, CANVAS), (32, 32, 32, 255))
    mono_black.alpha_composite(mono)
    mono_black.resize((192, 192), Image.LANCZOS).save(os.path.join(OUT_PREVIEW, "preview-mono.png"))
    print("预览 → tmpfiles/icons/preview-*.png")


if __name__ == "__main__":
    main()
