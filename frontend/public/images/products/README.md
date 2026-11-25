# 商品图

前端通过 `src/utils/productImages.ts` 取图：商品的 `mainImage` 有值时优先用，否则按商品名关键词匹配下面的品类图；都匹配不到用 `placeholder.svg`。

| 文件 | 对应品类 | 命中示例 |
| --- | --- | --- |
| `headphones-over-ear.jpg` | 头戴式耳机 | 静界头戴降噪耳机 |
| `earbuds-in-ear.jpg` | 入耳式真无线耳机 | 轻云降噪耳机 Air Lite |
| `table-lamp.jpg` | 桌面灯 / 氛围灯 | Luma 智能氛围灯、晨光桌面台灯 |
| `floor-lamp.jpg` | 落地灯 | 柔光护眼落地灯 |
| `portable-coffee-maker.jpg` | 便携 / 手冲咖啡机 | Orbit 便携咖啡机 |
| `drip-coffee-gift.jpg` | 挂耳咖啡 | 挂耳咖啡礼盒 20 包 |
| `knit-wear.jpg` | 针织衫 / 针织外套 | Cloud Knit 轻盈针织衫 |
| `backpack.jpg` | 双肩包 | Mori 极简双肩包 |
| `tote-bag.jpg` | 托特包 / 单肩包 | 极简单肩托特包 |
| `writing-tablet.jpg` | 手写板 | Note Air 智能手写板 |
| `placeholder.svg` | 兜底占位 | 任何匹配不到的品类 |

## 来源说明

这十张是**用 AI 生成的示意商品图**，仅用于毕设演示，不是真实在售商品的实拍照片。

- 生成时统一了 1:1 构图、浅灰无缝背景与柔和棚拍光线，便于在商品网格里并排显示；
- 生成平台会在图片右下角叠加「AI生成」标注，已按背景色补齐去除，图片内容未做其他修改；
- 若论文或答辩材料需要标注来源，请写「AI 生成示意图」，不要写成实拍。

不同品类的背景色调略有差异（部分图带墙地面分界），这是分批生成的结果，不影响品类辨识。
