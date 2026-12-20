-- Run with psql -X -v ON_ERROR_STOP=1 against the current database, before replacing it.
-- All deployments and background workers must remain stopped throughout the restore.
DO $guard$
BEGIN
    IF EXISTS (SELECT FROM pg_stat_activity WHERE datname=current_database()
                 AND pid<>pg_backend_pid() AND backend_type='client backend') THEN
        RAISE EXCEPTION 'Stop Chat and disconnect other clients first';
    END IF;
    IF (SELECT array_agg(version ORDER BY installed_rank) FROM public.flyway_schema_history WHERE success)
          IS DISTINCT FROM ARRAY['1','2']::varchar[]
       OR EXISTS (SELECT FROM public.flyway_schema_history WHERE NOT success)
       OR EXISTS (SELECT FROM information_schema.columns WHERE table_schema='public'
                    AND table_name='app_user' AND column_name='state') THEN
        RAISE EXCEPTION 'V2 restore forbidden. Keep current data and deploy compatible Chat';
    END IF;
END
$guard$;