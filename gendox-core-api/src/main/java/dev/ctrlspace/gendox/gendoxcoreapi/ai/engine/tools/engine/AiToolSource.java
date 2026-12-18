package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine;

import dev.ctrlspace.gendox.gendoxcoreapi.model.AiTools;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Message;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;

import java.util.List;

/** Server tools scoped to one private chat, resolved again when a turn resumes. */
public interface AiToolSource {
    List<AiTools> tools(Project project, Message prompt);
}
