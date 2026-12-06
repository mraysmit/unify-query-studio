SELECT "Customers"."country", COUNT("Orders"."order_id") AS "orders", SUM("Orders"."total") AS "revenue"
FROM "Customers"
INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
GROUP BY "Customers"."country"
ORDER BY SUM("Orders"."total") DESC
