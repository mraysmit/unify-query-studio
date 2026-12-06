SELECT "Products"."category", SUM("OrderItems"."quantity" * "OrderItems"."unit_price") AS "amount"
FROM "public"."Customers"
INNER JOIN "public"."Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
INNER JOIN "public"."OrderItems" ON "Orders"."order_id" = "OrderItems"."order_id"
INNER JOIN "public"."Products" ON "OrderItems"."product_id" = "Products"."product_id"
WHERE "Customers"."country" = 'USA'
GROUP BY "Products"."category"
ORDER BY "Products"."category"
