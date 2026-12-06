SELECT "Customers"."name", "Orders"."order_id"
FROM "Customers"
LEFT JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
