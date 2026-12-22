import commonConfig from 'src/configs/common.config.js'

const url = commonConfig.gendoxUrl

export default {
  getProfile: url + 'profile',
  deleteProfileCaches: () => `${url}profile/caches`,
  updateProfile: () => `${url}profile`,

  getAllUsers: () => `${url}users`,

  getPublicUsers: (page = 0, size = 10000) => `${url}users/public?page=${page}&size=${size}`,

  getProjectById: (organizationId, projectId) => `${url}organizations/${organizationId}/projects/${projectId}`,

  getProjectsByOrganization: organizationId => `${url}organizations/${organizationId}/projects`,

  getProjectStatistics: organizationId => `${url}organizations/${organizationId}/projects/statistics`,

  getAgentDefinition: (organizationId, projectId) => `${url}organizations/${organizationId}/projects/${projectId}/definition`,

  findDocumentsByCriteria: (organizationId, projectId, page, size, sort = 'createdAt,desc') =>
    `${url}organizations/${organizationId}/projects/${projectId}/documents/search?page=${page}&size=${size}&sort=${sort}`,

  getUsersInOrganizationByOrgId: organizationId => `${url}organizations/${organizationId}/users`,

  getAllProjectMembers: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/users`,

  updateProject: (organizationId, projectId) => `${url}organizations/${organizationId}/projects/${projectId}`,

  updateOrganization: organizationId => `${url}organizations/${organizationId}`,

  agentConnections: (organizationId, projectId) =>
    `${url}organizations/${organizationId}${projectId ? '/projects/' + projectId : ''}/connections`,
  agentAutomations: (organizationId, projectId) => `${url}organizations/${organizationId}/projects/${projectId}/automations`,

  getOrganizationConnectors: organizationId => `${url}organizations/${organizationId}/connectors`,

  getOrganizationConnector: (organizationId, connectorType) =>
    `${url}organizations/${organizationId}/connectors/${connectorType}`,

  upsertOrganizationConnector: (organizationId, connectorType) =>
    `${url}organizations/${organizationId}/connectors/${connectorType}`,

  deleteOrganizationConnector: (organizationId, connectorType) =>
    `${url}organizations/${organizationId}/connectors/${connectorType}`,

  createProject: organizationId => `${url}organizations/${organizationId}/projects`,

  createProjectFromDefinition: organizationId => `${url}organizations/${organizationId}/projects/definition`,

  createOrganization: () => `${url}organizations`,

  completionStatus: threadId => `${url}threads/${threadId}/completion-status`,

  postCompletionModel: projectId => `${url}messages/completions?projectId=${projectId}`,

  // getThreadsByCriteria: (projectIdIn) => {
  //   const projectIds = projectIdIn.join(",");
  //   return `${url}threads?projectIdIn=${projectIds}`;
  // },

  postSearchModel: (projectId, size, page) => `${url}messages/search?projectId=${projectId}&page=${page}&size=${size}`,

  getThreadsByCriteria: (projectIdIn, threadIdIn) => {
    let urlWithParams = `${url}threads?size=100&sort=conversationOrder,desc&minMessages=2`

    if (projectIdIn?.length > 0) {
      const projectIds = projectIdIn.join(',')
      urlWithParams += `&projectIdIn=${projectIds}`
    }

    if (threadIdIn?.length > 0) {
      const threadIds = threadIdIn.join(',')
      urlWithParams += `&threadIdIn=${threadIds}`
    }

    return urlWithParams
  },

  threadPreference: id => `${url}threads/${id}/preference`,

  getThreadMessagesByCriteria: (threadId, page = 0, size = 10, sort = 'createdAt,desc') =>
    `${url}threads/${threadId}/messages?page=${page}&size=${size}&sort=${sort}`,

  message: messageId => `${url}messages/${messageId}`,

  getThreadMessageAttachmentsBatch: (organizationId, threadId) =>
    `${url}organizations/${organizationId}/threads/${threadId}/messages/attachments`,

  documentSections: documentId => `${url}documents/${documentId}/sections`,

  documentInstance: (organizationId, projectId, documentId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/documents/${documentId}`,

  documentInstances: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/documents`,

  documentSection: (documentId, sectionId) => `${url}documents/${documentId}/sections/${sectionId}`,

  getDocumentById: documentId => `${url}documents/${documentId}`,

  updateSectionsOrder: documentId => `${url}documents/${documentId}/sections-order`,

  diffDocumentsPatchText: (documentIdA, documentIdB) =>
    `${url}documents/diff/patch-text?documentIds=${documentIdA}&documentIds=${documentIdB}`,

  uploadDocument: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/documents/upload`,

  uploadSingleDocument: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/documents/upload-single`,

  triggerJobs: (organizationId, projectId, jobName, projectIdParam) => {
    let urlWithParams = `${url}organizations/${organizationId}/projects/${projectId}/splitting/training?jobName=${jobName}`

    if (projectIdParam) {
      urlWithParams += `&projectId=${projectIdParam}`
    }

    return urlWithParams
  },

  getOrganizationById: organizationId => `${url}organizations/${organizationId}`,

  addProjectMember: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/members`,

  removeProjectMember: (organizationId, projectId, userId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/users/${userId}`,

  inviteProjectMember: organizationId => `${url}organizations/${organizationId}/invitations`,

  getProjectInvitations: organizationId => `${url}organizations/${organizationId}/invitations`,

  addOrganizationMember: organizationId => `${url}organizations/${organizationId}/users`,

  removeOrganizationMember: (organizationId, userId) => `${url}organizations/${organizationId}/users/${userId}`,

  updateOrganizationMember: (organizationId, userId) => `${url}organizations/${organizationId}/users/${userId}/roles`,

  getAiModelByCategory: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/ai-models/categories`,

  getAiModels: (organizationId, projectId) => `${url}organizations/${organizationId}/projects/${projectId}/ai-models`,

  getAiModelProviders: organizationId => `${url}organizations/${organizationId}/ai-models/providers`,

  organizationAiModels: (organizationId, modelId) =>
    `${url}organizations/${organizationId}/ai-models${modelId ? `/${modelId}` : ''}`,

  organizationAiModelTests: organizationId => `${url}organizations/${organizationId}/ai-model-tests`,

  aiModelKeys: organizationId => `${url}organizations/${organizationId}/model-keys`,

  updateAiModelKey: (organizationId, modelProviderKeyId) =>
    `${url}organizations/${organizationId}/model-keys/${modelProviderKeyId}`,

  deleteAiModelKey: (organizationId, modelProviderKeyId) =>
    `${url}organizations/${organizationId}/model-keys/${modelProviderKeyId}`,

  acceptInvitation: (email, token) => `${url}invitations/acceptance?email=${email}&token=${token}`,

  organizationPlans: organizationId => `${url}organizations/${organizationId}/organization-plans`,

  organizationUsage: organizationId => `${url}organizations/${organizationId}/usage`,

  cancelSubscriptionPlan: (organizationPlanId, organizationId) =>
    `${url}organizations/${organizationId}/organization-plans/${organizationPlanId}/cancel`,

  subscriptionPlans: organizationId => `${url}organizations/${organizationId}/subscription-plans`,

  getThreadMessageMetadata: (threadId, messageId) => `${url}threads/${threadId}/message-metadata/${messageId}`,

  // the artifacts an agent wrote in a thread (gendox-core#523)
  projectArtifacts: (organizationId, projectId) => `${url}organizations/${organizationId}/projects/${projectId}/artifacts`,
  artifacts: threadId => `${url}threads/${threadId}/artifacts`,
  artifact: (threadId, artifactId) => `${url}threads/${threadId}/artifacts/${artifactId}`,
  artifactVersion: (threadId, artifactId, version) => `${url}threads/${threadId}/artifacts/${artifactId}/versions/${version}`,
  // an artifact by its id, for anyone with a role on it, and its sharing (gendox-core#570)
  artifactById: artifactId => `${url}artifacts/${artifactId}`,
  artifactVersionById: (artifactId, version) => `${url}artifacts/${artifactId}/versions/${version}`,
  artifactSharing: artifactId => `${url}artifacts/${artifactId}/sharing`,
  artifactGeneralAccess: artifactId => `${url}artifacts/${artifactId}/sharing/general-access`,
  artifactMember: (artifactId, userId) => `${url}artifacts/${artifactId}/sharing/members/${userId}`,
  artifactChats: artifactId => `${url}artifacts/${artifactId}/chats`,
  artifactRestore: (artifactId, version) => `${url}artifacts/${artifactId}/versions/${version}/restore`,
  artifactPublic: artifactId => `${url}artifacts/${artifactId}/sharing/public`,
  artifactPeople: artifactId => `${url}artifacts/${artifactId}/people`,
  artifactDataCollection: (artifactId, collection) =>
    `${url}artifacts/${artifactId}/data/${encodeURIComponent(collection)}`,
  artifactDataDocument: (artifactId, collection, docId) =>
    `${url}artifacts/${artifactId}/data/${encodeURIComponent(collection)}/${encodeURIComponent(docId)}`,
  publicArtifact: publicId => `${url}public/artifacts/${publicId}`,

  deactivateUserById: userId => `${url}users/${userId}/deactivate`,

  deactivateOrganizationById: organizationId => `${url}organizations/${organizationId}/deactivate`,

  deactivateProjectById: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/deactivate`,

  aiApiKeys: organizationId => `${url}organizations/${organizationId}/api-keys`,

  deleteApiKey: (organizationId, apiKeyId) => `${url}organizations/${organizationId}/api-keys/${apiKeyId}`,

  updateApiKey: (organizationId, apiKeyId) => `${url}organizations/${organizationId}/api-keys/${apiKeyId}`,

  revealApiKey: (organizationId, apiKeyId) => `${url}organizations/${organizationId}/api-keys/${apiKeyId}/reveal`,

  organizationWebSite: organizationId => `${url}organizations/${organizationId}/websites`,

  updateOrganizationWebSite: (organizationId, organizationWebSiteId) =>
    `${url}organizations/${organizationId}/websites/${organizationWebSiteId}`,

  deleteOrganizationWebSite: (organizationId, organizationWebSiteId) =>
    `${url}organizations/${organizationId}/websites/${organizationWebSiteId}`,

  createWebScrapeWebSite: organizationId => `${url}organizations/${organizationId}/websites/web-scrape`,

  webScrapeSettings: (organizationId, integrationId) =>
    `${url}organizations/${organizationId}/integrations/${integrationId}/web-scrape/settings`,

  integration: (organizationId, integrationId) => `${url}organizations/${organizationId}/integrations/${integrationId}`,

  integrationsByOrganization: (organizationId, size = 100) =>
    `${url}integrations?organizationId=${organizationId}&size=${size}`,

  integrationActive: (organizationId, integrationId) =>
    `${url}organizations/${organizationId}/integrations/${integrationId}/active`,

  integrationsTrigger: organizationId => `${url}organizations/${organizationId}/integrations/trigger`,

  integrationTrigger: (organizationId, integrationId) =>
    `${url}organizations/${organizationId}/integrations/${integrationId}/trigger`,

  integrationSchedule: (organizationId, integrationId) =>
    `${url}organizations/${organizationId}/integrations/${integrationId}/schedule`,

  organizationIntegration: (organizationId, integrationId) =>
    `${url}organizations/${organizationId}/integrations/${integrationId}`,

  webScrapePages: (organizationId, integrationId, page = 0, size = 20, status, isSelected, hasContent, search) => {
    let urlWithParams = `${url}organizations/${organizationId}/integrations/${integrationId}/web-scrape/pages?page=${page}&size=${size}`

    if (status) {
      urlWithParams += `&status=${status}`
    }

    if (isSelected === true || isSelected === false) {
      urlWithParams += `&isSelected=${isSelected}`
    }

    if (hasContent === true || hasContent === false) {
      urlWithParams += `&hasContent=${hasContent}`
    }

    if (search) {
      urlWithParams += `&search=${encodeURIComponent(search)}`
    }

    return urlWithParams
  },

  webScrapePageSelection: (organizationId, integrationId) =>
    `${url}organizations/${organizationId}/integrations/${integrationId}/web-scrape/pages/selection`,

  webScrapePageContent: (organizationId, integrationId, pageId) =>
    `${url}organizations/${organizationId}/integrations/${integrationId}/web-scrape/pages/${pageId}/content`,

  webScrapeCrawl: (organizationId, integrationId) =>
    `${url}organizations/${organizationId}/integrations/${integrationId}/web-scrape/crawl`,

  webScrapeDeepCrawl: (organizationId, integrationId) =>
    `${url}organizations/${organizationId}/integrations/${integrationId}/web-scrape/deep-crawl`,

  webScrapeScrape: (organizationId, integrationId) =>
    `${url}organizations/${organizationId}/integrations/${integrationId}/web-scrape/scrape`,

  webScrapeBudget: organizationId => `${url}organizations/${organizationId}/web-scrape/budget`,

  chatThread: (organizationId, threadId) => `${url}organizations/${organizationId}/threads/${threadId}`,

  userLogout: () => `${url}users/logout`,

  getToolExamples: () => `${url}types/ai-tool-examples`,

  // Gendox (system) skills: the library agents add skills from; changes are super admin only
  skills: () => `${url}skills`,
  skill: name => `${url}skills/${encodeURIComponent(name)}`,
  skillTools: () => `${url}skills/tools`,

  createTask: (organizationId, projectId) => `${url}organizations/${organizationId}/projects/${projectId}/tasks`,

  duplicateTask: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/duplicate`,

  getTasks: (organizationId, projectId) => `${url}organizations/${organizationId}/projects/${projectId}/tasks`,

  taskRequest: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}`,

  createTaskNode: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/task-nodes`,

  createTaskNodesBatch: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/task-nodes/batch`,

  updateTaskNode: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/task-nodes`,

  getTaskNodeById: (organizationId, projectId, id) =>
    `${url}organizations/${organizationId}/projects/${projectId}/task-nodes?id=${id}`,

  getTaskNodesByTaskId: (organizationId, projectId, taskId, page = 0, size = 20) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/task-nodes?page=${page}&size=${size}`,

  getDocumentPages: (organizationId, projectId, taskId, page, size) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/document-pages?page=${page}&size=${size}`,

  getTaskNodesByCriteria: (organizationId, projectId, taskId, page, size, sort) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/task-nodes/search?page=${page}&size=${size}${
      sort ? `&sort=${sort}` : ''
    }`,

  getAnswerTaskNodes: (organizationId, projectId, taskId, page, size) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/answers/batch?page=${page}&size=${size}`,

  createTaskEdge: (organizationId, projectId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/task-edges`,

  getTaskEdgeById: (organizationId, projectId, id) =>
    `${url}organizations/${organizationId}/projects/${projectId}/task-edges?id=${id}`,

  getTaskEdgesByCriteria: (organizationId, projectId, page = 0, size = 20) =>
    `${url}organizations/${organizationId}/projects/${projectId}/task-edges/search?page=${page}&size=${size}`,

  executeTaskByType: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/execute`,

  getJobsByCriteria: (organizationId, projectId) => `${url}organizations/${organizationId}/projects/${projectId}/jobs`,

  stopJob: (organizationId, projectId, jobExecutionId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/jobs/${jobExecutionId}/stop`,

  getDeepThinkingSteps: (organizationId, projectId, jobExecutionId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/jobs/${jobExecutionId}/deep-thinking-steps`,

  deleteTaskNode: (organizationId, projectId, taskNodeId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/task-nodes/${taskNodeId}`,

  deleteTask: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}`,

  documentInsightsExportAllCSV: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/insights/export-csv`,

  documentInsightsExportCSV: (organizationId, projectId, taskId, documentNodeId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/documents/${documentNodeId}/insights/export-csv`,

  documentDigitizationExportCSV: (organizationId, projectId, taskId, documentNodeId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/documents/${documentNodeId}/digitization/export-csv`,

  reorderTaskQuestionNodes: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/questions/order`,

  createEOScript: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/earth-observation/eo-scripts`,

  getEOScripts: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/earth-observation/eo-scripts`,

  getLatestEOScript: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/earth-observation/eo-scripts/latest`,

  getEOGeometries: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/earth-observation/eo-geometries`,

  createEOGeometry: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/earth-observation/eo-geometries`,

  updateEOGeometry: (organizationId, projectId, taskId, geometryId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/earth-observation/eo-geometries/${geometryId}`,

  deleteEOGeometry: (organizationId, projectId, taskId, geometryId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/earth-observation/eo-geometries/${geometryId}`,

  deleteEOGeometries: (organizationId, projectId, taskId) =>
    `${url}organizations/${organizationId}/projects/${projectId}/tasks/${taskId}/earth-observation/eo-geometries`,

  // Document content (inline preview) + download
  viewDocumentContent: (threadId, documentId) => `${url}threads/${threadId}/documents/${documentId}/content`,

  downloadDocument: (threadId, documentId) => `${url}threads/${threadId}/documents/${documentId}/download`
}
