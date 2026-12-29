const RUNNING = ['STARTING', 'STARTED', 'STOPPING']

// The launch API gives us an execution ID. A restart keeps the instance ID and creates a new execution.
export const jobQuery = (id, current) =>
  current?.jobInstanceId != null ? { jobInstanceId: current.jobInstanceId } : { jobExecutionIdsIn: [id] }

export const followedJob = job => {
  const status = job?.status?.toUpperCase()
  const resuming = job?.resumeRequested && ['STOPPING', 'STOPPED', 'FAILED'].includes(status)
  if (!resuming && !RUNNING.includes(status)) return null

  return { id: job.jobExecutionId ?? job.id, status: resuming ? 'RESUMING' : status, job }
}
