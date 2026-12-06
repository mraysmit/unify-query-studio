SELECT "Customers"."country", COUNT(*) AS "orders"
FROM "public"."Customers"
INNER JOIN "public"."Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
GROUP BY "Customers"."country"
ORDER BY COUNT(*) DESC, "Customers"."country"
FETCH NEXT 3 ROWS ONLY
