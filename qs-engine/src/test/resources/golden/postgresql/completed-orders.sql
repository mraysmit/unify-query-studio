SELECT "Customers"."name" AS "customer", "Customers"."city", "Orders"."order_date", "Orders"."total", "Orders"."status"
FROM "public"."Customers"
INNER JOIN "public"."Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
WHERE "Orders"."total" >= 100 AND "Orders"."status" = 'Completed'
ORDER BY "Orders"."order_date" DESC, "Orders"."order_id"
