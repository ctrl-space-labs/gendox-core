/**
 * Converts a Gendox user profile to a thread user profile.
 *
 * @param {GendoxUserProfile} gendoxUserProfile - The Gendox user profile to convert.
 * @returns {ThreadUserProfile} The converted thread user profile.
 */
const toThreadHeaderInfo = (gendoxUserProfile) => {
  return {
    id: gendoxUserProfile.id,
    fullName: gendoxUserProfile.name,
    email: gendoxUserProfile.email,
  };
};

/**
 * Converts a Project to a thread agent.
 *
 * @param {Project} project - The project to convert.
 * @returns {ThreadAgent} The converted thread agent.
 */
const projectToAgent = (project) => {
  const projectAgent = project.projectAgent || {};
  return {
    id: projectAgent.userId || '',
    userId: projectAgent.userId || '',
    agentId: projectAgent.id || '',
    projectId: project.id || '',
    fullName: projectAgent.agentName || 'Unknown Agent',
    role: "Agent",
    description: project.description || '',
    // how the chat looks: welcome message, suggested questions, theme, colours, disclaimer and branding
    chatSettings: projectAgent.chatSettings || null,
    // the agent's own model; the chat may use another one chosen on this device
    completionModelName: projectAgent.completionModel?.name || null,
  };
};

/**
 * Converts a Gendox thread to a thread entry using the provided agents.
 *
 * @param {GendoxThread} thread - The thread to convert.
 * @param {ThreadAgent[]} agents - The array of thread agents.
 * @returns {ThreadEntry} The converted thread entry.
 */
const gendoxThreadToThreadEntry = (thread, agents) => {
  // Find the agent matching one of the thread members.
  let agent = agents.find((agent) =>
    thread.chatThreadMembers.some((member) => member.userId === agent.userId)
  );

  return {
    agent: agent,
    id: thread.id,
    threadId: thread.id,
    threadName: thread.name,
    status: thread.preference?.status || 'ACTIVE',
    sortRank: thread.preference?.sortRank,
    threadCreatedAt: thread.createdAt,
    latestMessageValue: thread.latestMessageValue,
    latestMessageCreatedAt: thread.latestMessageCreatedAt
  };
};

/**
 * Converts a Gendox message to a thread message.
 *
 * @param {GendoxMessage} message - The message to convert.
 * @returns {ThreadMessage} The converted thread message.
 */
const gendoxMessageToThreadMessage = (message) => {
  return {
    messageId: message.id,
    createdBy: message.createdBy || 'anonymous',
    message: message.value,
    sections: message.messageSections,
    createdAt: message.createdAt,
    role: message.role,
    toolName: message.name,
    toolCallId: message.toolCallId,
    toolCalls: message.toolCalls,
    inputTokens: message.inputTokens,
    attachments: message.attachments || [],
    reasoningContent: message.reasoningContent || null,
    feedback: message.feedback ?? null,
    feedbackComment: message.feedbackComment || null
  };
};


const threadConverters = {
  toThreadHeaderInfo,
  projectToAgent,
  gendoxThreadToThreadEntry,
  gendoxMessageToThreadMessage,
};

export default threadConverters;
