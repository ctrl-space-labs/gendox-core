import { useEffect, useState } from 'react'
import useActiveScope from 'src/hooks/useActiveScope'
import organizationService from 'src/gendox-sdk/organizationService'
import { getToken } from 'src/components/agent/useAgent'
import OrgScope from 'src/components/organization/OrgScope'
import AppLayout from 'src/layouts/AppLayout'

const RANGES = [7, 30, 90]

const count = value => Math.round(value).toLocaleString()
const usd = value => `$${(Number(value) || 0).toFixed(2)}`
const isoDay = daysAgo => new Date(Date.now() - daysAgo * 86400000).toISOString().slice(0, 10)

// sums the usage rows by a key
const sumBy = (rows, key) =>
  Object.values(
    rows.reduce((sums, row) => {
      const k = key(row)
      const sum = (sums[k] ??= { name: k, modelCalls: 0, inputTokens: 0, outputTokens: 0, webSearches: 0, cost: 0 })
      sum.modelCalls += row.modelCalls
      sum.inputTokens += row.inputTokens
      sum.outputTokens += row.outputTokens
      sum.webSearches += row.webSearches
      sum.cost += Number(row.cost) || 0

      return sums
    }, {})
  )

const Breakdown = ({ title, rows }) => (
  <div className='card'>
    <div className='card-h'>
      <h3>{title}</h3>
    </div>
    <div className='scroll'>
      <table className='table'>
        <thead>
          <tr>
            <th />
            <th className='num'>Model calls</th>
            <th className='num'>Tokens in</th>
            <th className='num'>Tokens out</th>
            <th className='num'>Web searches</th>
            <th className='num'>Estimated cost</th>
          </tr>
        </thead>
        <tbody>
          {rows.map(row => (
            <tr key={row.name} style={{ cursor: 'default' }}>
              <td>{row.name}</td>
              <td className='num'>{count(row.modelCalls)}</td>
              <td className='num'>{count(row.inputTokens)}</td>
              <td className='num'>{count(row.outputTokens)}</td>
              <td className='num'>{count(row.webSearches)}</td>
              <td className='num'>{usd(row.cost)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  </div>
)

/**
 * The organization's usage per day, agent and model, from GET organizations/{o}/usage.
 */
const UsagePage = () => {
  const { organizationId } = useActiveScope()
  const [days, setDays] = useState(30)
  const [rows, setRows] = useState(null)

  useEffect(() => {
    if (!organizationId) return
    organizationService
      .getUsage(organizationId, isoDay(days - 1), isoDay(0), getToken())
      .then(r => setRows(r.data ?? []))
      .catch(() => setRows([]))
  }, [organizationId, days])

  const [total] = sumBy(rows ?? [], () => 'total')
  const byDay = Object.fromEntries(sumBy(rows ?? [], row => row.date).map(d => [d.name, d]))
  const tokens = d => (d ? d.inputTokens + d.outputTokens : 0)
  const chartDays = Array.from({ length: days }, (_, i) => isoDay(days - 1 - i))
  const max = Math.max(1, ...chartDays.map(day => tokens(byDay[day])))
  const bySpend = list => list.sort((a, b) => b.cost - a.cost || tokens(b) - tokens(a))

  return (
    <main className='content'>
      <OrgScope tab='usage' />

      <div className='row' style={{ gap: 8 }}>
        {RANGES.map(value => (
          <button
            key={value}
            type='button'
            className={`chip${days === value ? ' on' : ''}`}
            onClick={() => setDays(value)}
          >
            Last {value} days
          </button>
        ))}
      </div>

      {rows && (
        <>
          <div className='grid' style={{ gridTemplateColumns: 'repeat(auto-fit, minmax(200px, 1fr))' }}>
            {[
              ['Estimated cost', usd(total?.cost)],
              ['Model calls', count(total?.modelCalls ?? 0)],
              ['Tokens in · out', `${count(total?.inputTokens ?? 0)} · ${count(total?.outputTokens ?? 0)}`],
              ['Web searches', count(total?.webSearches ?? 0)]
            ].map(([label, value]) => (
              <div key={label} className='card card-b meter'>
                <span className='muted'>{label}</span>
                <b className='num' style={{ fontSize: 22 }}>
                  {value}
                </b>
              </div>
            ))}
          </div>

          <div className='card'>
            <div className='card-h'>
              <h3>Tokens per day</h3>
              <span className='sp' />
              <span className='faint sm'>Most in a day: {count(max)}</span>
            </div>
            <div className='card-b usage-bars'>
              {chartDays.map(day => (
                <i
                  key={day}
                  style={{ height: `${(tokens(byDay[day]) / max) * 100}%` }}
                  title={`${day}: ${count(tokens(byDay[day]))} tokens, ${usd(byDay[day]?.cost)}`}
                />
              ))}
            </div>
          </div>

          <Breakdown title='By agent' rows={bySpend(sumBy(rows, row => row.projectName || 'No single agent'))} />
          <Breakdown title='By model' rows={bySpend(sumBy(rows, row => row.model || 'Model not recorded'))} />

          <p className='faint sm'>
            Days are UTC. The cost is an estimate at each model&apos;s current price; your provider&apos;s bill is the
            record.
          </p>
        </>
      )}
    </main>
  )
}

UsagePage.getLayout = page => (
  <AppLayout page='organization' title='Usage' crumb='Organization'>
    {page}
  </AppLayout>
)

UsagePage.pageConfig = {
  applyEffectiveOrgAndProjectIds: true
}

export default UsagePage
