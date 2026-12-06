SELECT "Customers"."country"
FROM "Customers"
INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
GROUP BY "Customers"."country"
ORDER BY SUM("Orders"."total") DESC
