SELECT "Customers"."country", COUNT(*) AS "orders", SUM("Orders"."total") AS "revenue"
FROM "public"."Customers"
INNER JOIN "public"."Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
GROUP BY "Customers"."country"
ORDER BY SUM("Orders"."total") DESC
