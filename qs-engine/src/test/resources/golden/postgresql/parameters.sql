SELECT "order_id"
FROM "public"."Orders"
WHERE "total" >= :MinTotal AND "order_date" >= :From AND "status" = :Status
ORDER BY "order_id"
