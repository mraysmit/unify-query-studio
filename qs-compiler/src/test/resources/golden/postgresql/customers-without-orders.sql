SELECT "Customers"."name", "Customers"."country"
FROM "public"."Customers"
LEFT JOIN "public"."Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
WHERE "Orders"."order_id" IS NULL
