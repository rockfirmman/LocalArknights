-- 仅在数据目录为空、容器首次初始化时执行
CREATE DATABASE IF NOT EXISTS `arknights`
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_general_ci;

-- 业务账号与权限（与 LocalArknights_rootlocation/config.json 的 database 节点一致）
CREATE USER IF NOT EXISTS 'ark'@'%' IDENTIFIED BY 'Passwd';
GRANT ALL PRIVILEGES ON `arknights`.* TO 'ark'@'%';
FLUSH PRIVILEGES;
