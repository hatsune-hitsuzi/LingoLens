BEGIN;

DO $$
DECLARE
    old_prefix CONSTANT TEXT := 'http://159.75.140.18:9000/lingolens';
    new_prefix CONSTANT TEXT := 'http://hitsuzi.japaneast.cloudapp.azure.com:9000/lingolens';
    target RECORD;
    affected_rows BIGINT;
BEGIN
    FOR target IN
        SELECT
            columns.table_schema,
            columns.table_name,
            columns.column_name,
            columns.data_type
        FROM information_schema.columns AS columns
        WHERE columns.table_schema = 'public'
          AND columns.data_type IN (
              'character',
              'character varying',
              'text',
              'json',
              'jsonb'
          )
        ORDER BY columns.table_name, columns.ordinal_position
    LOOP
        IF target.data_type IN ('json', 'jsonb') THEN
            EXECUTE format(
                'UPDATE %I.%I
                    SET %I = replace(%I::text, $1, $2)::%s
                  WHERE %I::text LIKE ''%%'' || $1 || ''%%''',
                target.table_schema,
                target.table_name,
                target.column_name,
                target.column_name,
                target.data_type,
                target.column_name
            )
            USING old_prefix, new_prefix;
        ELSE
            EXECUTE format(
                'UPDATE %I.%I
                    SET %I = replace(%I, $1, $2)
                  WHERE %I LIKE ''%%'' || $1 || ''%%''',
                target.table_schema,
                target.table_name,
                target.column_name,
                target.column_name,
                target.column_name
            )
            USING old_prefix, new_prefix;
        END IF;

        GET DIAGNOSTICS affected_rows = ROW_COUNT;
        IF affected_rows > 0 THEN
            RAISE NOTICE 'Updated %.%: % row(s)',
                target.table_name,
                target.column_name,
                affected_rows;
        END IF;
    END LOOP;
END
$$;

COMMIT;
