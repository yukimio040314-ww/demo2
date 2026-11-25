type ProductImageSource = {
  id?: number
  productId?: number
  name?: string
  productName?: string
  categoryId?: number
  mainImage?: string
  image?: string
}

const IMAGE_DIR = '/images/products/'

/** 匹配不到任何品类时用中性占位图：宁可留白，也不要给托特包配一张耳机图。 */
const PLACEHOLDER = IMAGE_DIR + 'placeholder.svg'

/**
 * 按品类匹配，规则从具体到宽泛排列，先命中先用。
 * 同一品类的不同型号共用一张图（三个降噪耳机都是头戴/入耳两类），
 * 这样比"每件商品随机分一张图"更不容易出现明显错配。
 */
const rules: { image: string; keywords: string[] }[] = [
  { image: 'headphones-over-ear.jpg', keywords: ['头戴', 'over-ear'] },
  { image: 'earbuds-in-ear.jpg', keywords: ['入耳', '真无线', 'air lite', '轻云'] },
  { image: 'drip-coffee-gift.jpg', keywords: ['挂耳'] },
  { image: 'tote-bag.jpg', keywords: ['托特', '单肩'] },
  { image: 'backpack.jpg', keywords: ['双肩包', '背包', '书包'] },
  { image: 'floor-lamp.jpg', keywords: ['落地灯', '立灯'] },
  { image: 'portable-coffee-maker.jpg', keywords: ['咖啡机', '手冲'] },
  { image: 'table-lamp.jpg', keywords: ['台灯', '桌灯', '氛围灯', '灯'] },
  { image: 'knit-wear.jpg', keywords: ['针织', '毛衣', '衫', '外套', '卫衣', 'sweater', 'knit'] },
  { image: 'writing-tablet.jpg', keywords: ['手写板', '平板', 'tablet'] },
  { image: 'headphones-over-ear.jpg', keywords: ['耳机', 'headphone', 'earbud'] },
  { image: 'portable-coffee-maker.jpg', keywords: ['咖啡', 'coffee'] }
]

export function resolveProductImage(product: ProductImageSource = {}) {
  const assignedImage = product.mainImage?.trim() || product.image?.trim()
  if (assignedImage) return assignedImage

  const productName = `${product.name || product.productName || ''}`.toLowerCase()
  const matched = rules.find(rule => rule.keywords.some(keyword => productName.includes(keyword)))
  return matched ? IMAGE_DIR + matched.image : PLACEHOLDER
}

export function handleProductImageError(event: Event, product: ProductImageSource = {}) {
  const image = event.currentTarget as HTMLImageElement
  image.onerror = null
  const fallback = resolveProductImage({ ...product, mainImage: undefined, image: undefined })
  // 占位图本身也加载失败时不再替换，否则会触发 error 循环
  if (image.src.endsWith(fallback)) return
  image.src = fallback
}
