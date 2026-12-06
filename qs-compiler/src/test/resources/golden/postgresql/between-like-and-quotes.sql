SELECT "customer_id", "name"
FROM "public"."Customers"
WHERE "customer_id" >= 2 AND "customer_id" <= 9 AND "name" LIKE '%a%' AND "name" <> 'O''Brien'
ORDER BY "customer_id"
