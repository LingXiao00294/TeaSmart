-- V4: 数据库表结构加固与种子数据修正

-- B-01: 商品规格支持软删除，避免更新商品规格时触发 cart_item_spec 外键冲突
ALTER TABLE product_spec ADD COLUMN deleted SMALLINT NOT NULL DEFAULT 0;

-- B-10: 用户令牌版本号，用于改密等敏感操作后立即吊销旧 JWT
ALTER TABLE app_user ADD COLUMN token_version INT NOT NULL DEFAULT 0;

-- I-02: 下线 V2 种子数据中指向不存在文件的示例轮播图
UPDATE banner
SET status = 0, deleted = 1
WHERE image IN ('/uploads/banner1.jpg', '/uploads/banner2.jpg', '/uploads/banner3.jpg');

-- N-03: 订单表补充支付时间字段并回填历史已支付订单，用于准确统计今日营收与接单
ALTER TABLE tea_order ADD COLUMN paid_at TIMESTAMP;
UPDATE tea_order SET paid_at = COALESCE(updated_at, created_at) WHERE status IN (1, 2, 3) AND paid_at IS NULL;
CREATE INDEX idx_order_paid_at ON tea_order(paid_at);

-- B-02: 清理非法购物车数量并增加正数约束
DELETE FROM cart_item WHERE quantity <= 0;
ALTER TABLE cart_item ADD CONSTRAINT chk_cart_item_quantity CHECK (quantity > 0);

-- B-02 & B-11: 订单与订单明细数量和金额非负约束
ALTER TABLE order_item ADD CONSTRAINT chk_order_item_qty_price CHECK (quantity > 0 AND price >= 0) NOT VALID;
ALTER TABLE tea_order ADD CONSTRAINT chk_tea_order_total_amount CHECK (total_amount >= 0) NOT VALID;

-- B-11: 商品价格与规格加价非负约束
ALTER TABLE product ADD CONSTRAINT chk_product_price CHECK (price >= 0) NOT VALID;
ALTER TABLE product_spec ADD CONSTRAINT chk_product_spec_price_diff CHECK (price_diff >= 0) NOT VALID;

-- 新写入立即受约束。逐项验证存量，保留异常交易供人工核账。
DO $$
DECLARE
    item RECORD;
BEGIN
    FOR item IN SELECT * FROM (VALUES
        ('order_item', 'chk_order_item_qty_price'),
        ('tea_order', 'chk_tea_order_total_amount'),
        ('product', 'chk_product_price'),
        ('product_spec', 'chk_product_spec_price_diff')
    ) AS checks(table_name, constraint_name)
    LOOP
        BEGIN
            EXECUTE format('ALTER TABLE %I VALIDATE CONSTRAINT %I', item.table_name, item.constraint_name);
        EXCEPTION WHEN check_violation THEN
            RAISE WARNING '表 % 存在异常历史数据，约束 % 未验证，请核查并修复', item.table_name, item.constraint_name;
        END;
    END LOOP;
END $$;

-- N-05: 仅在仍为 V3 原始文本时修正知识库预置促销文案，避免承诺未实现的折扣或错误标价
UPDATE knowledge
SET content = '欢迎注册成为茶小智会员，具体优惠活动请以门店及点单页实际展示为准。',
    updated_at = now()
WHERE title = '会员优惠'
  AND content = '注册即享首单 9 折优惠，累计消费满 100 元升级银卡会员享 8.5 折。';

UPDATE knowledge
SET content = '生椰拿铁（¥11起）选用椰乳搭配浓缩咖啡，丝滑细腻，欢迎品尝。',
    updated_at = now()
WHERE title = '新品推荐'
  AND content = '生椰拿铁限时特价 ¥9.9，活动截止本月底。';
