INSERT INTO gendox_core.types (type_category, name, description)
VALUES ('CONNECTOR_TYPE', 'AGENT_CONNECTION', 'Named connection for private agent tools');

ALTER TABLE gendox_core.organization_connectors
    ADD COLUMN connection_name VARCHAR(48),
    ADD COLUMN project_id UUID REFERENCES gendox_core.projects(id) ON DELETE CASCADE,
    ADD CONSTRAINT project_connection_has_name CHECK (project_id IS NULL OR connection_name IS NOT NULL),
    DROP CONSTRAINT uq_org_connectors_org_type;

CREATE UNIQUE INDEX uq_org_connectors_org_type ON gendox_core.organization_connectors (organization_id, connector_type_id)
    WHERE connection_name IS NULL;
CREATE UNIQUE INDEX uq_org_connection_name ON gendox_core.organization_connectors (organization_id, connection_name)
    WHERE project_id IS NULL;
CREATE UNIQUE INDEX uq_project_connection_name ON gendox_core.organization_connectors (organization_id, project_id, connection_name)
    WHERE project_id IS NOT NULL;
