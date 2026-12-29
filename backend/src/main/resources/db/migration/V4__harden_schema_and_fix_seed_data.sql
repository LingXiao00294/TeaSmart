-- V4: 数据库表结构加固与种子数据修正

-- B-01: 商品规格支持软删除，避免更新商品规格时触发 cart_item_spec 外键冲突
ALTER TABLE product_spec ADD COLUMN deleted SMALLINT NOT NULL DEFAULT 0;

-- B-10: 用户令牌版本号，用于改密等敏感操作后立即吊销旧 JWT
ALTER TABLE app_user ADD COLUMN token_version INT NOT NULL DEFAULT 0;
