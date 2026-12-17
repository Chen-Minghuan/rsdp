\set ON_ERROR_STOP on
\pset pager off
-- 仅用于接收 2026-11-12 历史字典的目标环境。默认只读，不进入 schema、reset 或 Flyway。
-- 在目标库停止应用写入后，用独立 psql 会话预览。显式指定已核对的缺码集合才可补齐。
\if :{?restore_material_codes}
  BEGIN;
  SET LOCAL lock_timeout = '5s';
  LOCK TABLE public.category_dict, public.dict_alias IN SHARE ROW EXCLUSIVE MODE;
\else
  BEGIN READ ONLY;
\endif

-- 按原码还原。已有同码词条只核对名称与状态，不重排、不覆盖自定义内容。
-- 网布允许保留已知的 fabric:WB 同名项，其他新歧义必须先复核。
WITH historical(code, name, sort_no) AS (
    VALUES ('MESH', '网布', 20), ('FABRIC', '布艺', 21),
           ('PLASTIC', '塑料', 22), ('PB', '人造板/板式覆膜', 23)
), checked AS (
    SELECT h.*,
           CASE
               WHEN d.dict_code IS NOT NULL THEN
                   CASE WHEN d.status = 'active' AND d.dict_name = h.name
                        THEN 'present' ELSE 'conflict' END
               WHEN EXISTS (
                   SELECT FROM public.category_dict x
                   WHERE x.dict_type IN ('material', 'fabric') AND x.status = 'active'
                     AND (upper(trim(x.dict_code)) IN (h.code, h.name)
                          OR (upper(trim(x.dict_name)) IN (h.code, h.name)
                              AND NOT (h.code = 'MESH' AND x.dict_type = 'fabric'
                                       AND x.dict_code = 'WB' AND x.dict_name = '网布'))
                          OR upper(trim(x.dict_name_en)) IN (h.code, h.name)
                          OR EXISTS (
                              SELECT FROM jsonb_array_elements_text(nullif(trim(x.aliases), '')::jsonb) a(value)
                              WHERE upper(trim(a.value)) IN (h.code, h.name)
                          ))
               ) OR EXISTS (
                   SELECT FROM public.dict_alias a
                   WHERE a.dict_type IN ('material', 'fabric')
                     AND upper(trim(a.alias_name)) IN (h.code, h.name)
                     AND NOT (a.dict_type = 'material' AND a.dict_code = h.code)
               ) THEN 'conflict'
               ELSE 'missing'
           END AS state
    FROM historical h
    LEFT JOIN public.category_dict d ON d.dict_type = 'material' AND d.dict_code = h.code
)
SELECT jsonb_object_agg(code, state) AS states,
       bool_or(state = 'conflict') AS blocked,
       coalesce(string_agg(code, ',' ORDER BY code COLLATE "C") FILTER (WHERE state = 'missing'), '') AS missing,
       coalesce(jsonb_agg(jsonb_build_object('code', code, 'name', name, 'sort_no', sort_no))
                FILTER (WHERE state = 'missing'), '[]'::jsonb) AS additions
FROM checked
\gset compat_

\echo :compat_states
\echo missing_codes :compat_missing
\if :compat_blocked
  DO $$ BEGIN RAISE EXCEPTION 'Material dictionary conflict. No changes made.'; END $$;
\endif

\if :{?restore_material_codes}
  SELECT :'compat_missing' = '' OR :'compat_missing' = :'restore_material_codes' AS matches_preview
  \gset compat_
  \if :compat_matches_preview
    WITH inserted AS (
        INSERT INTO public.category_dict (dict_type, dict_code, dict_name, sort_order, status)
        SELECT 'material', code, name, sort_no, 'active'
        FROM jsonb_to_recordset(:'compat_additions'::jsonb) AS r(code text, name text, sort_no int)
        RETURNING *
    )
    INSERT INTO public.audit_log (table_name, record_id, action, new_value, operator)
    SELECT 'category_dict', 'material:' || dict_code, 'CREATE',
           jsonb_build_object('dictType', dict_type, 'dictCode', dict_code, 'dictName', dict_name,
                              'sortOrder', sort_order, 'status', status),
           current_user
    FROM inserted
    RETURNING record_id;
    COMMIT;
  \else
    DO $$ BEGIN RAISE EXCEPTION 'Material code set changed. Preview again.'; END $$;
  \endif
\else
  ROLLBACK;
\endif
