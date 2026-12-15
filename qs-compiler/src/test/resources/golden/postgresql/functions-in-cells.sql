SELECT "order_id", CASE WHEN "status" IS NOT NULL THEN CAST("status" AS VARCHAR) ELSE 'none' END AS "status", CAST("total" AS VARCHAR) AS "total_text"
FROM "public"."Orders"
WHERE EXTRACT(MONTH FROM "order_date") = 10
ORDER BY "order_id"
