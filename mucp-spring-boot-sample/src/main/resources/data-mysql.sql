INSERT INTO mucp_driver (id, class_name, version, connector_type, system_types, protocols, priority, auth_strategy, enabled)
VALUES ('db-web-driver', 'com.omni.framework.mucp.sample.driver.SampleDbDriver', '3.0.0',
        'database-connector', 'mysql,web', 'jdbc,https,http', 80, 'oauth2-demo', 1)
ON DUPLICATE KEY UPDATE
  class_name    = VALUES(class_name),
  version       = VALUES(version),
  connector_type = VALUES(connector_type),
  system_types  = VALUES(system_types),
  protocols     = VALUES(protocols),
  priority      = VALUES(priority),
  auth_strategy = VALUES(auth_strategy),
  enabled       = VALUES(enabled);
