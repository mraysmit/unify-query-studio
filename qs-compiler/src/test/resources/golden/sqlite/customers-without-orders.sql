SELECT "Customers"."name", "Customers"."country"
FROM "Customers"
LEFT JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
WHERE "Orders"."order_id" IS NULL
