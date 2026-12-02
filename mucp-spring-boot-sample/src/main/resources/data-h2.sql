MERGE INTO mucp_driver (id, class_name, version, connector_type, system_types, protocols, priority, auth_strategy, enabled)
KEY (id) VALUES (
  'db-web-driver',
  'com.omni.framework.mucp.sample.driver.SampleDbDriver',
  '3.0.0',
  'database-connector',
  'web',
  'https,http',
  80,
  'oauth2-demo',
  TRUE
);
