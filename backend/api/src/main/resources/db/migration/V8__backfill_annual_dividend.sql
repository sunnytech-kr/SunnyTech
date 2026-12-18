-- Only repair the published price and the latest successful analysis.
-- A windowed derived table materializes the candidates before updating valuation.
UPDATE valuation v
SET annual_dividend_per_unit_krw = (
    SELECT SUM(FLOOR(GREATEST(0,
               m.generation_kwh * m.smp_price_krw_per_kwh
               + m.generation_kwh * 0.001 * p.rec_weight * m.rec_price_krw
               - p.monthly_cost_krw) / p.total_issued_units))
    FROM plant p
    JOIN forecast f ON f.plant_id = p.id AND f.horizon_months = 12
    JOIN forecast_month m ON m.forecast_id = f.id
    WHERE p.id = v.plant_id AND f.id = v.forecast_id
      AND p.rec_weight IS NOT NULL AND p.monthly_cost_krw IS NOT NULL
      AND p.total_issued_units > 0
    HAVING COUNT(*) = 12 AND MIN(m.generation_kwh) >= 0 AND MIN(m.rec_price_krw) >= 0
       AND MIN(DAYOFMONTH(m.target_month)) = 1 AND MAX(DAYOFMONTH(m.target_month)) = 1
       AND MIN(m.target_month) = MIN(f.start_month)
       AND TIMESTAMPDIFF(MONTH, MIN(m.target_month), MAX(m.target_month)) = 11
)
WHERE annual_dividend_per_unit_krw IS NULL AND valuation_status = 'SUCCESS'
  AND v.id IN (
      SELECT ranked.id FROM (
          SELECT x.id, pp.valuation_id AS published_id,
                 ROW_NUMBER() OVER (PARTITION BY x.plant_id ORDER BY x.valued_at DESC, x.id DESC) AS position_no
          FROM valuation x
          JOIN plant p ON p.id = x.plant_id AND p.issued_at IS NOT NULL
          JOIN plant_price pp ON pp.plant_id = p.id AND pp.version = p.current_version
          WHERE x.valuation_status = 'SUCCESS'
      ) ranked
      WHERE ranked.position_no = 1 OR ranked.id = ranked.published_id
  );
