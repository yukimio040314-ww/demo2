USE mall;
INSERT INTO sys_user (username, password, nickname, role) VALUES
('buyer', '$2a$10$XxK/DZSqqBpIesyEwlqwweAn5q5CmMrj1u7.CS1g9OUy2n92ZPR2W', '演示买家', 'BUYER'),
('seller', '$2a$10$XxK/DZSqqBpIesyEwlqwweAn5q5CmMrj1u7.CS1g9OUy2n92ZPR2W', '演示卖家', 'SELLER'),
('admin', '$2a$10$XxK/DZSqqBpIesyEwlqwweAn5q5CmMrj1u7.CS1g9OUy2n92ZPR2W', '系统管理员', 'ADMIN')
ON DUPLICATE KEY UPDATE password = VALUES(password), nickname = VALUES(nickname);
INSERT INTO product_category (name, parent_id) VALUES ('数码产品', 0), ('家居用品', 0), ('服装鞋包', 0)
ON DUPLICATE KEY UPDATE name = VALUES(name);
-- Demo catalog and address data make the purchase flow runnable after a fresh schema import.
INSERT INTO product (seller_id, category_id, name, brand, description, price, stock, sales, version, status)
SELECT u.id, c.id, 'Quiet Air Pro 降噪耳机', 'QUIET AIR', '通勤降噪耳机，适合长时间佩戴。', 899.00, 80, 2380, 0, 1 FROM sys_user u JOIN product_category c ON c.name = '数码产品' AND u.username = 'seller' WHERE NOT EXISTS (SELECT 1 FROM product WHERE name = 'Quiet Air Pro 降噪耳机');
INSERT INTO product (seller_id, category_id, name, brand, description, price, stock, sales, version, status)
SELECT u.id, c.id, 'Luma 智能氛围灯', 'LUMA', '可调节色温的智能氛围灯。', 269.00, 120, 1620, 0, 1 FROM sys_user u JOIN product_category c ON c.name = '家居用品' AND u.username = 'seller' WHERE NOT EXISTS (SELECT 1 FROM product WHERE name = 'Luma 智能氛围灯');
INSERT INTO product (seller_id, category_id, name, brand, description, price, stock, sales, version, status)
SELECT u.id, c.id, 'Cloud Knit 轻盈针织衫', 'CLOUD FORM', '轻盈柔软的日常针织衫。', 399.00, 60, 980, 0, 1 FROM sys_user u JOIN product_category c ON c.name = '服装鞋包' AND u.username = 'seller' WHERE NOT EXISTS (SELECT 1 FROM product WHERE name = 'Cloud Knit 轻盈针织衫');
INSERT INTO product (seller_id, category_id, name, brand, description, price, stock, sales, version, status)
SELECT u.id, c.id, 'Orbit 便携咖啡机', 'ORBIT', '适合通勤和旅行的便携咖啡机。', 649.00, 45, 760, 0, 1 FROM sys_user u JOIN product_category c ON c.name = '家居用品' AND u.username = 'seller' WHERE NOT EXISTS (SELECT 1 FROM product WHERE name = 'Orbit 便携咖啡机');
INSERT INTO product (seller_id, category_id, name, brand, description, price, stock, sales, version, status)
SELECT u.id, c.id, 'Mori 极简双肩包', 'MORI STUDIO', '简约耐用的通勤双肩包。', 529.00, 75, 620, 0, 1 FROM sys_user u JOIN product_category c ON c.name = '服装鞋包' AND u.username = 'seller' WHERE NOT EXISTS (SELECT 1 FROM product WHERE name = 'Mori 极简双肩包');
INSERT INTO product (seller_id, category_id, name, brand, description, price, stock, sales, version, status)
SELECT u.id, c.id, 'Note Air 智能手写板', 'NOTE AIR', '轻便高效的智能手写板。', 459.00, 55, 510, 0, 1 FROM sys_user u JOIN product_category c ON c.name = '数码产品' AND u.username = 'seller' WHERE NOT EXISTS (SELECT 1 FROM product WHERE name = 'Note Air 智能手写板');
INSERT INTO user_address (user_id, receiver, phone, province, city, district, detail, is_default)
SELECT id, '演示买家', '13800000000', '上海市', '上海市', '浦东新区', '智能商城演示地址 1 号', 1 FROM sys_user WHERE username = 'buyer' AND NOT EXISTS (SELECT 1 FROM user_address a WHERE a.user_id = sys_user.id);

INSERT IGNORE INTO product_stock (product_id, stock, sales)
SELECT id, IFNULL(stock, 0), IFNULL(sales, 0) FROM product;
