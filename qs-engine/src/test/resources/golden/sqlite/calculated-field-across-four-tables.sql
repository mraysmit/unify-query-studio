SELECT "Products"."category", SUM("OrderItems"."quantity" * "OrderItems"."unit_price") AS "amount"
FROM "Customers"
INNER JOIN "Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
INNER JOIN "OrderItems" ON "Orders"."order_id" = "OrderItems"."order_id"
INNER JOIN "Products" ON "OrderItems"."product_id" = "Products"."product_id"
WHERE "Customers"."country" = 'USA'
GROUP BY "Products"."category"
ORDER BY "Products"."category"
