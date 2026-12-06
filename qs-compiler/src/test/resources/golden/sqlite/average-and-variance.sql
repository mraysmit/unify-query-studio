SELECT "status", AVG("total") AS "average", (SUM(CAST("total" AS DOUBLE) * CAST("total" AS DOUBLE)) - CAST(SUM("total") AS DOUBLE) * CAST(SUM("total") AS DOUBLE) / COUNT("total")) / CASE WHEN COUNT("total") = 1 THEN NULL ELSE COUNT("total") - 1 END AS "variance"
FROM "Orders"
GROUP BY "status"
ORDER BY "status"
