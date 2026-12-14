SELECT "status", AVG("total") AS "average", CASE WHEN COUNT("total") > 1 THEN CAST(COUNT("total") * SUM("total" * "total") - SUM("total") * SUM("total") AS DOUBLE) / (COUNT("total") * (COUNT("total") - 1)) ELSE NULL END AS "variance"
FROM "Orders"
GROUP BY "status"
ORDER BY "status"
