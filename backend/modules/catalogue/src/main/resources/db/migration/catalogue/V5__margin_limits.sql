-- Prices that follow the cost, and the least a price must leave after the cost.
ALTER TABLE catalogue.category ADD COLUMN min_margin numeric CHECK (min_margin >= 0 AND min_margin < 100);
ALTER TABLE catalogue.price_rule ADD COLUMN markup numeric CHECK (markup >= 0 AND markup <= 10000), DROP CONSTRAINT price_rule_check1, ADD CONSTRAINT price_rule_one_way CHECK (num_nonnulls(price, discount, markup) = 1);
ALTER TABLE catalogue.price_list ADD COLUMN round_to numeric CHECK (round_to > 0), ADD COLUMN keep_margin boolean NOT NULL DEFAULT false,
    ADD COLUMN state text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'WAITING', 'REFUSED'));

/* The least margin of a category, or of the nearest one above it that has one. */
CREATE FUNCTION catalogue.least_margin(category uuid) RETURNS numeric LANGUAGE sql STABLE AS $$
    WITH RECURSIVE up AS (SELECT c.parent_id, c.min_margin, 0 AS steps FROM catalogue.category c WHERE c.id = $1
        UNION ALL SELECT c.parent_id, c.min_margin, up.steps + 1 FROM catalogue.category c JOIN up ON c.id = up.parent_id WHERE up.steps < 20 AND up.min_margin IS NULL)
    SELECT min_margin FROM up WHERE min_margin IS NOT NULL ORDER BY steps LIMIT 1
$$;

/* The one place that works out the price of a rule. NULL when the item lacks what the rule needs. With a least margin, a lower price is raised to it. */
CREATE FUNCTION catalogue.rule_price(price numeric, discount numeric, markup numeric, sales numeric, cost numeric, round_to numeric, decimals integer, lowest numeric) RETURNS numeric LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE WHEN lowest IS NOT NULL AND cost IS NOT NULL AND p.amount * (100 - lowest) < cost * 100 THEN round(ceil(cost * 100 / (100 - lowest) / p.step) * p.step, decimals) ELSE p.amount END
      FROM (SELECT CASE WHEN price IS NOT NULL THEN price ELSE round(round(w.amount / w.step) * w.step, decimals) END AS amount, w.step
              FROM (SELECT coalesce(round_to, power(10::numeric, -decimals)) AS step, CASE WHEN discount IS NOT NULL THEN sales * (100 - discount) / 100 ELSE cost * (100 + markup) / 100 END AS amount) w) p
$$;
