SELECT "order_id", "order_date"
FROM "public"."Orders"
WHERE "order_date" >= DATE '2026-10-15' AND ("status" = 'Completed' OR "status" = 'Shipped')
ORDER BY "order_id"
