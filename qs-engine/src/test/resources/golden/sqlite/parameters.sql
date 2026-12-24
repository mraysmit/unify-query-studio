SELECT "order_id"
FROM "Orders"
WHERE "total" >= :MinTotal AND "order_date" >= :From AND "status" = :Status
ORDER BY "order_id"
