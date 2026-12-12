SELECT "name"
FROM "public"."Customers"
WHERE EXISTS (SELECT "OrderItems"."item_id" AS "item_id", "OrderItems"."order_id" AS "order_id", "OrderItems"."product_id" AS "product_id", "OrderItems"."quantity" AS "quantity", "OrderItems"."unit_price" AS "unit_price", "Orders"."order_id" AS "order_id0", "Orders"."customer_id" AS "customer_id", "Orders"."order_date" AS "order_date", "Orders"."status" AS "status", "Orders"."total" AS "total"
FROM "public"."OrderItems"
INNER JOIN "public"."Orders" ON "OrderItems"."order_id" = "Orders"."order_id"
WHERE "Customers"."customer_id" = "Orders"."customer_id" AND "OrderItems"."quantity" >= 2)
ORDER BY "name"
