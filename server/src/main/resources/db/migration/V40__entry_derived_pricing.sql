-- 只对新版录入创建的商品启用含税出厂价倍率，历史商品保留目录售价。
ALTER TABLE rspu_master ADD COLUMN IF NOT EXISTS derived_pricing boolean NOT NULL DEFAULT false;
