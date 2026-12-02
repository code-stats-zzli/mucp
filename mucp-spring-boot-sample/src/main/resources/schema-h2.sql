-- MUCP 示例业务表：与 MUCP 自身无关，只用来证明 starter 与业务数据源共存时
-- 初始化顺序正确（MucpDriverRegistry 声明了 @DependsOnDatabaseInitialization）。
CREATE TABLE IF NOT EXISTS mucp_connect_audit (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  endpoint_key VARCHAR(64)  NOT NULL,
  connector    VARCHAR(64)  NOT NULL,
  system_key   VARCHAR(64)  NOT NULL,
  mucp_driver  VARCHAR(64)  NOT NULL,
  created_at   TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
