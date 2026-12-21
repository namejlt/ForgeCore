-- ForgeCore V006: qualify trigger function lookup paths for runtime connections
CREATE OR REPLACE FUNCTION forgecore.require_workflow_draft_for_graph_change()
RETURNS trigger LANGUAGE plpgsql SET search_path = forgecore, pg_catalog AS $$
DECLARE v_id uuid; v_status varchar(20);
BEGIN
    v_id := COALESCE(NEW.workflow_version_id, OLD.workflow_version_id);
    SELECT status INTO v_status FROM fc_workflow_version WHERE id = v_id;
    IF v_status IS DISTINCT FROM 'draft' THEN
        RAISE EXCEPTION 'workflow graph can only be changed while version is draft';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;
