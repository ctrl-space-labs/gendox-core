import axios from 'axios'
import apiRequests from 'src/configs/apiRequest'

const getThreadMessagesByCriteria = async (chatThreadId, token) => {
  let headers = {
    'Content-Type': 'application/json'
  }
  if (token) {
    headers.Authorization = 'Bearer ' + token
  }
  return axios.get(apiRequests.getThreadMessagesByCriteria(chatThreadId, 0, 100), { headers })
}

const getThreadsByCriteria = async (projectIdIn, threadIdIn, token, page = 0) => {
  let headers = {
    'Content-Type': 'application/json'
  }
  if (token) {
    headers.Authorization = 'Bearer ' + token
  }
  return axios.get(apiRequests.getThreadsByCriteria(projectIdIn, threadIdIn), { headers, params: { page } })
}

const savePreference = (threadId, preference, token) => {
  return axios.put(apiRequests.threadPreference(threadId), preference, { headers: { Authorization: 'Bearer ' + token } })
}

/**
 * Sets the feedback on an answer: PUT messages/{messageId}. Only feedback and feedbackComment are read.
 * @param messageId
 * @param payload - { feedback: 1 | -1 | null, feedbackComment }
 * @param token - none for a visitor of a public thread
 */
const updateMessage = async (messageId, payload, token) => {
  let headers = {
    'Content-Type': 'application/json'
  }
  if (token) {
    headers.Authorization = 'Bearer ' + token
  }
  return axios.put(apiRequests.message(messageId), payload, { headers })
}

/**
 * Get Thread Message Metadata By Message Id
 * @param threadId
 * @param messageId
 * @param token
 * @returns {Promise<axios.AxiosResponse<ThreadMessageMetadata>>}
 */
const getThreadMessageMetadataByMessageId = async (threadId, messageId, token) => {
  let headers = {
    'Content-Type': 'application/json'
  }
  if (token) {
    headers.Authorization = 'Bearer ' + token
  }
  return axios.get(apiRequests.getThreadMessageMetadata(threadId, messageId), { headers })

}
/**
 * 
 * @param {*} organizationId 
 * @param {*} threadId 
 * @param {*} messageIds 
 * @param {*} token 
 * @returns 
 */
const getMessageAttachmentsBatch = async (organizationId, threadId, messageIds, token) => {
  let headers = { 'Content-Type': 'application/json' }
  if (token) headers.Authorization = 'Bearer ' + token

  return axios.post(
    apiRequests.getThreadMessageAttachmentsBatch(organizationId, threadId),
    { messageIds },
    { headers }
  )
}


/**
 * Update Chat Thread
 * @param organizationId
 * @param threadId
 * @param updatedChatThreadPayload
 * @param token
 * @returns {Promise<axios.AxiosResponse<ChatThread>>}
 */
const updateChatThread = async (organizationId, threadId, updatedChatThreadPayload, token) => {
  return axios.put(apiRequests.chatThread(organizationId, threadId), updatedChatThreadPayload, {
    headers: {
      'Content-Type': 'application/json',
      Authorization: 'Bearer ' + token
    }
  })
}

/**
 * Delete Chat Thread
 * @param organizationId
 * @param threadId
 * @param token
 * @returns {Promise<axios.AxiosResponse<ChatThread>>}
 */
const deleteChatThread = async (organizationId, threadId, token) => {
  return axios.delete(apiRequests.chatThread(organizationId, threadId), {
    headers: {
      'Content-Type': 'application/json',
      Authorization: 'Bearer ' + token
    }
  })
}

export default {
  getThreadMessagesByCriteria,
  getThreadsByCriteria,
  getThreadMessageMetadataByMessageId,
  updateMessage,
  getMessageAttachmentsBatch,
  updateChatThread,
  savePreference,
  deleteChatThread
}
