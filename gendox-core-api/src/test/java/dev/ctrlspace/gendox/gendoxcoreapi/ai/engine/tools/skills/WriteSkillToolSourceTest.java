package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.skills;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.AiToolRegistry;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.ToolExecutionContext;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.ToolsHandlerAdvice;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AgentSkill;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Message;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.UserProfile;
import dev.ctrlspace.gendox.gendoxcoreapi.services.skills.SkillService;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WriteSkillToolSourceTest {

    private final ObjectMapper mapper = JsonMapper.shared();
    private final SkillService skills = mock(SkillService.class);
    private final SecurityUtils security = mock(SecurityUtils.class);
    private final AiToolRegistry registry = new AiToolRegistry(List.of(), mapper, new ToolsHandlerAdvice());
    private final WriteSkillToolSource source = new WriteSkillToolSource(registry, skills, security, mapper);
    private final Project project = new Project();
    private final Message prompt = new Message();

    @BeforeEach
    void setUp() {
        project.setId(UUID.randomUUID());
        project.setProjectAgent(new ProjectAgent());
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(new UserProfile(), null, List.of()));
        when(security.isSignedInPerson()).thenReturn(true);
        mayEdit(true);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void mayEdit(boolean allowed) {
        when(security.hasAuthority(any(UserProfile.class), eq("OP_UPDATE_PROJECT"),
                argThat(c -> c != null && c.getProjectIds().contains(project.getId().toString())))).thenReturn(allowed);
    }

    @Test
    void anEditorsCallAsksFirstAndSavesTheSkillOnTheAgent() throws Exception {
        when(skills.saveAgentSkill(project.getProjectAgent(), "text", true))
                .thenReturn(AgentSkill.builder().name("reports").build());

        var tool = source.tools(project, prompt).getFirst();

        assertTrue(tool.isRequiresApproval());
        // not in the global registry, where a skill or an agent tool could bring it without the approval
        assertFalse(registry.supports("write_skill"));
        var context = new ToolExecutionContext(project, project.getProjectAgent(), prompt, List.of(), tool, null);
        assertEquals("{\"name\":\"reports\",\"status\":\"saved\"}",
                registry.execute("write_skill", mapper.valueToTree("{\"content\":\"text\",\"replace\":true}"), context).toString());
    }

    @Test
    void nobodyElseIsOfferedIt() {
        mayEdit(false);
        assertTrue(source.tools(project, prompt).isEmpty());

        mayEdit(true);
        when(security.isSignedInPerson()).thenReturn(false);
        assertTrue(source.tools(project, prompt).isEmpty());
    }
}
