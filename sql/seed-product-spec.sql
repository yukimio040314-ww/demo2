-- 商品结构化参数种子数据
-- 第一段：耳机 3 件（覆盖"可判优 / 不可比 / 文本"三类参数，数值贴近真实产品）
-- 第二段：家居 / 服装 / 数码各一组（演示值，非厂商参数），保证"按规格比较"在多品类可用
-- 可重复执行：依赖 uk_product_spec(product_id, spec_key) 做 upsert

USE mall;

INSERT INTO product_spec (product_id, spec_key, spec_value, unit, compare_direction, sort_no) VALUES
-- Quiet Air Pro 降噪耳机 ¥899：旗舰，续航与降噪都最强
(1,   '续航',      '36',  '小时', 'HIGHER_BETTER', 10),
(1,   '重量',      '5.2', 'g',    'NONE',          20),
(1,   '降噪深度',  '42',  'dB',   'HIGHER_BETTER', 30),
(1,   '蓝牙版本',  '5.3', NULL,   'HIGHER_BETTER', 40),
(1,   '佩戴方式',  '入耳式', NULL, 'NONE',          50),
(1,   '快充',      '10 分钟充 5 小时', NULL, 'NONE', 60),
-- 轻云降噪耳机 Air Lite ¥299：轻、便宜，但单次续航与降噪明显弱
(101, '续航',      '8',   '小时', 'HIGHER_BETTER', 10),
(101, '重量',      '4.5', 'g',    'NONE',          20),
(101, '降噪深度',  '25',  'dB',   'HIGHER_BETTER', 30),
(101, '蓝牙版本',  '5.2', NULL,   'HIGHER_BETTER', 40),
(101, '佩戴方式',  '入耳式', NULL, 'NONE',          50),
(101, '快充',      '10 分钟充 2 小时', NULL, 'NONE', 60),
-- 静界头戴降噪耳机 ¥799：降噪接近旗舰，头戴形态重量不可与入耳比
(102, '续航',      '30',  '小时', 'HIGHER_BETTER', 10),
(102, '重量',      '250', 'g',    'NONE',          20),
(102, '降噪深度',  '38',  'dB',   'HIGHER_BETTER', 30),
(102, '蓝牙版本',  '5.3', NULL,   'HIGHER_BETTER', 40),
(102, '佩戴方式',  '头戴式', NULL, 'NONE',          50),
(102, '快充',      '10 分钟充 6 小时', NULL, 'NONE', 60)
ON DUPLICATE KEY UPDATE
    spec_value        = VALUES(spec_value),
    unit              = VALUES(unit),
    compare_direction = VALUES(compare_direction),
    sort_no           = VALUES(sort_no);

-- 其余品类演示参数：家居 / 服装 / 数码各一组
-- 注意：以下数值是按演示商品人工设定的，不是厂商参数，仅用于让"按规格比较"在多品类可用
INSERT INTO product_spec (product_id, spec_key, spec_value, unit, compare_direction, sort_no) VALUES
-- 灯：103 桌面台灯 / 104 落地灯 / 2 氛围灯
(103, '亮度',     '600',  '流明', 'HIGHER_BETTER', 10),
(103, '显色指数', '90',   'Ra',   'HIGHER_BETTER', 20),
(103, '功率',     '8',    'W',    'LOWER_BETTER',  30),
(103, '色温调节', '无级调光', NULL, 'NONE',          40),
(104, '亮度',     '1200', '流明', 'HIGHER_BETTER', 10),
(104, '显色指数', '95',   'Ra',   'HIGHER_BETTER', 20),
(104, '功率',     '12',   'W',    'LOWER_BETTER',  30),
(104, '色温调节', '三档',  NULL,  'NONE',          40),
(2,   '亮度',     '300',  '流明', 'HIGHER_BETTER', 10),
(2,   '显色指数', '80',   'Ra',   'HIGHER_BETTER', 20),
(2,   '功率',     '6',    'W',    'LOWER_BETTER',  30),
(2,   '色温调节', '1600 万色', NULL, 'NONE',        40),
-- 咖啡机：4 便携意式 / 105 便携手冲（无压萃取，压力项只对 4 有意义）
(4,   '水箱容量', '80',   'ml',   'HIGHER_BETTER', 10),
(4,   '萃取压力', '15',   'bar',  'HIGHER_BETTER', 20),
(4,   '重量',     '680',  'g',    'LOWER_BETTER',  30),
(4,   '供电方式', '内置电池', NULL, 'NONE',          40),
(105, '水箱容量', '300',  'ml',   'HIGHER_BETTER', 10),
(105, '重量',     '420',  'g',    'LOWER_BETTER',  30),
(105, '供电方式', '无需供电', NULL, 'NONE',          40),
-- 包：5 双肩包 / 108 通勤双肩包 / 109 单肩托特包
(5,   '容量',   '22',   'L',    'HIGHER_BETTER', 10),
(5,   '重量',   '780',  'g',    'LOWER_BETTER',  20),
(5,   '电脑仓', '15.6', '英寸', 'NONE',          30),
(5,   '防水',   '防泼水', NULL, 'NONE',          40),
(108, '容量',   '18',   'L',    'HIGHER_BETTER', 10),
(108, '重量',   '620',  'g',    'LOWER_BETTER',  20),
(108, '电脑仓', '14',   '英寸', 'NONE',          30),
(108, '防水',   '防泼水', NULL, 'NONE',          40),
(109, '容量',   '12',   'L',    'HIGHER_BETTER', 10),
(109, '重量',   '450',  'g',    'LOWER_BETTER',  20),
(109, '电脑仓', '无',    NULL,   'NONE',          30),
(109, '防水',   '不防水', NULL, 'NONE',          40),
-- 针织：3 针织衫 / 107 针织外套
(3,   '克重',     '280', 'g',  'LOWER_BETTER', 10),
(3,   '面料',     '精梳棉', NULL, 'NONE',        20),
(3,   '版型',     '宽松',  NULL, 'NONE',        30),
(107, '克重',     '220', 'g',  'LOWER_BETTER', 10),
(107, '面料',     '羊毛混纺', NULL, 'NONE',      20),
(107, '版型',     '直筒',  NULL, 'NONE',        30),
-- 手写板：6 标准版 / 110 便携版
(6,   '屏幕尺寸', '10.3', '英寸', 'NONE',         10),
(6,   '压感级数', '4096', '级',   'HIGHER_BETTER', 20),
(6,   '重量',     '380',  'g',    'LOWER_BETTER',  30),
(6,   '续航',     '20',   '小时', 'HIGHER_BETTER', 40),
(110, '屏幕尺寸', '10.3', '英寸', 'NONE',         10),
(110, '压感级数', '8192', '级',   'HIGHER_BETTER', 20),
(110, '重量',     '420',  'g',    'LOWER_BETTER',  30),
(110, '续航',     '30',   '小时', 'HIGHER_BETTER', 40)
ON DUPLICATE KEY UPDATE
    spec_value        = VALUES(spec_value),
    unit              = VALUES(unit),
    compare_direction = VALUES(compare_direction),
    sort_no           = VALUES(sort_no);
