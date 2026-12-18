export function scheduleCron(frequency, time, custom) {
  if (frequency === 'event') return null
  if (frequency === 'custom') return custom.trim()
  const [hour, minute] = time.split(':').map(Number)
  return `0 ${minute} ${hour} * * ${frequency === 'weekdays' ? 'MON-FRI' : '*'}`
}

export function describeSchedule(cron) {
  if (!cron) return 'On demand'
  const fields = /^0 (\d{1,2}) (\d{1,2}) \* \* (MON-FRI|\*)$/.exec(cron)
  if (!fields) return cron + ' UTC'
  const [, minute, hour, days] = fields
  return `${days === '*' ? 'Daily' : 'Weekdays'} at ${hour.padStart(2, '0')}:${minute.padStart(2, '0')} UTC`
}

export function localTime(instant) {
  return new Date(instant).toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    year: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
    timeZoneName: 'short'
  })
}
