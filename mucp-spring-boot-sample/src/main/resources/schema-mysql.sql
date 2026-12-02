CREATE TABLE IF NOT EXISTS mucp_driver (
  id            VARCHAR(64) NOT NULL PRIMARY KEY,
  class_name    VARCHAR(255) NOT NULL,
  version       VARCHAR(32),
  driver_class  VARCHAR(255),
  database_type VARCHAR(32),
  connector_type VARCHAR(64),
  system_types  VARCHAR(255),
  protocols     VARCHAR(255),
  priority      INT NOT NULL DEFAULT 0,
  auth_strategy VARCHAR(64),
  enabled       TINYINT(1) NOT NULL DEFAULT 1
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
