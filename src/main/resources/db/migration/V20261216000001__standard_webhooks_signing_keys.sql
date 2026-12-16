-- Signing keys now use the Standard Webhooks serialization:
--   symmetric  {"secret": "whsec_<base64>", "public_key": null, "expiration": ...}
--   asymmetric {"secret": "whsk_<base64 seed>", "public_key": "whpk_<base64>", "expiration": ...}
-- Legacy secrets were bare UUIDs whose text was used as the HMAC key. Wrapping the same
-- 36 bytes as whsec_<base64> keeps the HMAC key, so existing consumers are not affected.
UPDATE subscription s
SET signatures = (
    SELECT coalesce(jsonb_agg(
               CASE
                   WHEN k.elem->>'secret' LIKE 'whsec\_%' OR k.elem->>'secret' LIKE 'whsk\_%' THEN k.elem
                   ELSE jsonb_set(k.elem, '{secret}',
                                  to_jsonb('whsec_' || encode(convert_to(k.elem->>'secret', 'UTF8'), 'base64')))
               END ORDER BY k.ord), '[]'::jsonb)
    FROM jsonb_array_elements(s.signatures) WITH ORDINALITY AS k(elem, ord)
)
WHERE EXISTS (
    SELECT 1 FROM jsonb_array_elements(s.signatures) e
    WHERE e->>'secret' NOT LIKE 'whsec\_%' AND e->>'secret' NOT LIKE 'whsk\_%'
);
