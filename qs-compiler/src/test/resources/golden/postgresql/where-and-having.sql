SELECT "Customers"."country", SUM("Orders"."total") AS "revenue"
FROM "public"."Customers"
INNER JOIN "public"."Orders" ON "Customers"."customer_id" = "Orders"."customer_id"
WHERE "Customers"."country" <> 'Italy'
GROUP BY "Customers"."country"
HAVING SUM("Orders"."total") > 400
ORDER BY SUM("Orders"."total") DESC
