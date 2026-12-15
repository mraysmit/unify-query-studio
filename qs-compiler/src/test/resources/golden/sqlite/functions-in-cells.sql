SELECT "order_id", CASE WHEN "status" IS NOT NULL THEN CAST("status" AS TEXT) ELSE 'none' END AS "status", CAST("total" AS TEXT) AS "total_text"
FROM "Orders"
WHERE CAST(STRFTIME('%m', "order_date") AS INTEGER) = 10
ORDER BY "order_id"
