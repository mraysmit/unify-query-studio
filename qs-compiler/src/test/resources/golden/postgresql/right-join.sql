SELECT "Customers"."name", "Orders"."order_id"
FROM "public"."Orders"
RIGHT JOIN "public"."Customers" ON "Orders"."customer_id" = "Customers"."customer_id"
