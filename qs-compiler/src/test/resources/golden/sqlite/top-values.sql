SELECT "Customers"."country", COUNT("Orders"."order_id") AS "orders"
FROM "Customers"
INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
GROUP BY "Customers"."country"
ORDER BY COUNT("Orders"."order_id") DESC, "Customers"."country"
LIMIT 3
