-- Run with psql -v ON_ERROR_STOP=1 before the first application start.
-- Existing UTF8 volumes are accepted by behavior, not by the spelling of LC_CTYPE.
DO $preflight$
DECLARE
    locale text;
BEGIN
    SELECT datctype INTO locale FROM pg_database WHERE datname = current_database();
    IF current_setting('server_encoding') <> 'UTF8'
       OR lower('СпОрТ ЁЖ') <> 'спорт ёж'
       OR NOT (regexp_split_to_array(lower(trim(' Игры ,  СпОрТ , зима')), '[[:space:]]*,[[:space:]]*')
               @> ARRAY['спорт']) THEN
        RAISE EXCEPTION 'MellTok requires UTF8 and Cyrillic lower() for search/tags. Encoding %, LC_CTYPE %. Use C.UTF-8 on a NEW cluster and restore a verified copy. Keep the existing volume.',
            current_setting('server_encoding'), locale;
    END IF;
END
$preflight$;
