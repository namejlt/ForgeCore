-- Repair historical run progress projections and stale approvals.
-- New runs persist start/end/quality/skip node executions in runtime code.

INSERT INTO forgecore.fc_node_execution (
    id, organization_id, run_id, node_key, node_type, iteration_no, status,
    input_snapshot, output_snapshot, started_at, completed_at, created_at, updated_at
)
SELECT
    gen_random_uuid(),
    r.organization_id,
    r.id,
    n->>'key',
    lower(n->>'type'),
    0,
    CASE
        WHEN lower(n->>'type') = 'quality_gate' AND EXISTS (
            SELECT 1
            FROM jsonb_array_elements(COALESCE(v.spec_json->'edges', '[]'::jsonb)) e
            WHERE e->>'toKey' = n->>'key'
              AND NULLIF(e->>'condition', '') IS NOT NULL
        ) THEN 'skipped'
        ELSE 'succeeded'
    END,
    COALESCE(n->'config', '{}'::jsonb),
    jsonb_build_object(
        'summary', CASE lower(n->>'type')
            WHEN 'start' THEN '流程已开始（历史运行投影回填）'
            WHEN 'end' THEN '流程已完成（历史运行投影回填）'
            WHEN 'quality_gate' THEN '质量门禁结果已按历史运行完成状态回填'
            ELSE '历史运行节点投影回填'
        END,
        'backfilled', true
    ),
    COALESCE(r.started_at, r.created_at),
    COALESCE(r.completed_at, r.updated_at, now()),
    now(),
    now()
FROM forgecore.fc_workflow_run r
JOIN forgecore.fc_workflow_version v
  ON v.organization_id = r.organization_id AND v.id = r.workflow_version_id
CROSS JOIN LATERAL jsonb_array_elements(COALESCE(v.spec_json->'nodes', '[]'::jsonb)) n
WHERE r.status = 'completed'
  AND lower(COALESCE(n->>'type', '')) IN ('start', 'end', 'quality_gate')
  AND NOT EXISTS (
      SELECT 1 FROM forgecore.fc_node_execution ne
      WHERE ne.organization_id = r.organization_id
        AND ne.run_id = r.id
        AND ne.node_key = n->>'key'
        AND ne.iteration_no = 0
  )
ON CONFLICT (run_id, node_key, iteration_no) DO NOTHING;

-- A completed run must not keep unfinished nodes. Demote inconsistent projections
-- so the UI never reports completion while executable work is still active.
UPDATE forgecore.fc_workflow_run r
SET status = 'blocked', updated_at = now()
WHERE r.status = 'completed'
  AND EXISTS (
      SELECT 1 FROM forgecore.fc_node_execution ne
      WHERE ne.organization_id = r.organization_id
        AND ne.run_id = r.id
        AND ne.status IN ('pending', 'ready', 'running', 'waiting_approval', 'failed', 'blocked')
  );

UPDATE forgecore.fc_node_execution ne
SET status = CASE r.status
        WHEN 'cancelled' THEN 'cancelled'
        WHEN 'terminated' THEN 'cancelled'
        WHEN 'failed' THEN 'failed'
        ELSE 'blocked'
    END,
    error_code = CASE WHEN r.status IN ('blocked', 'failed') THEN COALESCE(ne.error_code, 'RUN_INTERRUPTED') ELSE ne.error_code END,
    error_message = CASE WHEN r.status IN ('blocked', 'failed') THEN COALESCE(ne.error_message, 'Run ended before this node reached a terminal state') ELSE ne.error_message END,
    completed_at = COALESCE(ne.completed_at, now()),
    updated_at = now()
FROM forgecore.fc_workflow_run r
WHERE ne.organization_id = r.organization_id
  AND ne.run_id = r.id
  AND r.status IN ('blocked', 'failed', 'cancelled', 'terminated')
  AND ne.status IN ('pending', 'ready', 'running', 'waiting_approval');

-- Close approvals left behind by terminal runs so "待我确认" only contains
-- approvals that can still affect an active run.
UPDATE forgecore.fc_approval a
SET status = 'cancelled',
    decision = 'cancel',
    comment = COALESCE(a.comment, 'Run already reached a terminal state'),
    decided_at = COALESCE(a.decided_at, now())
FROM forgecore.fc_workflow_run r
WHERE a.organization_id = r.organization_id
  AND a.run_id = r.id
  AND r.status IN ('completed', 'failed', 'cancelled', 'terminated')
  AND a.status IN ('pending', 'escalated', 'information_required');
