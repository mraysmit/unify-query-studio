SELECT "order_id", "order_date"
FROM "Orders"
WHERE "order_date" >= '2026-10-15' AND ("status" = 'Completed' OR "status" = 'Shipped')
ORDER BY "order_id"
