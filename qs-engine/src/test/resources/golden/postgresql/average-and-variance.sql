SELECT "status", AVG("total") AS "average", VAR_SAMP("total") AS "variance"
FROM "public"."Orders"
GROUP BY "status"
ORDER BY "status"
