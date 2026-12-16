INSERT INTO subscription(id, tenant_id, url, status, event_types, signatures) VALUES
(gen_random_uuid(), 'tenant-01', 'http://localhost:8888/test', 'enabled','{"order.created", "order.shipped"}', '[{ "secret": "whsec_MmE4MDZlZGUtYWE0MS00ZTE5LTkzYzYtM2FmOGYzMzI1Yzgx", "public_key": null, "expiration": null }, { "secret": "whsec_ZWY1OWM1ZTctOGExNC00YjYzLTk5YzEtZmFhNDkxOTUyOTc2", "public_key": null, "expiration": null }]')
;
