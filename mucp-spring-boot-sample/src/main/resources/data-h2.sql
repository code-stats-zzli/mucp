-- database 来源驱动的示例行：id/class_name/version/connector_type/system_types 等列由
-- application.yml 的 db-registry.query 读取后反射加载。小类驱动带 className@version，
-- connector_type 指向 database-connector（能力层），system_types/protocols 为其适配范围。
MERGE INTO mucp_driver (id, class_name, version, connector_type, system_types, protocols, priority, auth_strategy, enabled)
KEY (id) VALUES (
  'db-web-driver',
  'com.omni.framework.mucp.sample.driver.SampleDbDriver',
  '3.0.0',
  'database-connector',
  'mysql,web',
  'jdbc,https,http',
  80,
  'oauth2-demo',
  TRUE
);
