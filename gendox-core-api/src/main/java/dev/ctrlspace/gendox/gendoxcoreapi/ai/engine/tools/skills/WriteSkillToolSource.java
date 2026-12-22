package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.skills;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.AiToolRegistry;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.AiToolSource;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.DefinedToolHandler;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.ToolExecutionContext;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiTools;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Message;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.UserProfile;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.AccessCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.services.skills.SkillService;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Set;

/**
 * Offers write_skill, with which an agent saves a skill on itself. A skill changes the agent for everyone who
 * uses it, so only a person who may edit the agent is offered the tool, and every call waits for their yes.
 * The handler is not a bean: in the global registry a skill or an agent tool could bring it without the approval.
 */
@Component
@RequiredArgsConstructor
public class WriteSkillToolSource implements AiToolSource {

    static final String DEFINITION = """
            {
              "name": "write_skill",
              "description": "Save a skill on this agent: instructions you will read in later conversations. Use it when the user asks you to remember how to do something, or after you work out how to use a new data source: what it holds, how to query it, which fields matter, units, how fresh it is. Write one skill per topic or source. Never put passwords, keys or personal data in a skill. The user sees the text and must allow it. To change a skill, read it with read_skill first, then send the whole new text with replace true.",
              "parameters": {
                "type": "object",
                "required": ["content"],
                "properties": {
                  "content": {
                    "type": "string",
                    "description": "The whole SKILL.md: front matter between --- lines with name (lowercase letters, numbers and dashes) and description (when to use the skill), then the instructions in Markdown."
                  },
                  "replace": {
                    "type": "boolean",
                    "description": "True to replace this agent's skill of the same name. Leave out for a new skill."
                  }
                },
                "additionalProperties": false
              }
            }
            """;

    record Args(String content, Boolean replace) {
    }

    private final AiToolRegistry registry;
    private final SkillService skillService;
    private final SecurityUtils securityUtils;
    private final ObjectMapper objectMapper;

    // Resolved again when a turn resumes, so the right to edit is also checked after the approval.
    @Override
    public List<AiTools> tools(Project project, Message prompt) {
        boolean canEditAgent = securityUtils.isSignedInPerson()
                && SecurityContextHolder.getContext().getAuthentication().getPrincipal() instanceof UserProfile user
                && securityUtils.hasAuthority(user, "OP_UPDATE_PROJECT",
                        AccessCriteria.builder().projectIds(Set.of(project.getId().toString())).build());
        return canEditAgent ? List.of(registry.bind(new Handler(), true)) : List.of();
    }

    private final class Handler extends DefinedToolHandler {
        private Handler() {
            super(objectMapper, DEFINITION);
        }

        @Override
        public JsonNode execute(JsonNode arguments, ToolExecutionContext context) throws GendoxException {
            Args args = readArguments(objectMapper, arguments, Args.class);
            var skill = skillService.saveAgentSkill(context.agent(), args.content(), Boolean.TRUE.equals(args.replace()));
            return objectMapper.createObjectNode().put("name", skill.getName()).put("status", "saved");
        }
    }
}
