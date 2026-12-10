-- H2 仅用于本地小样本与契约测试，不支持 MySQL 的 JSON 生成列语法，这里只保留同名列。
ALTER TABLE programs ADD COLUMN catalog_school VARCHAR(120);
