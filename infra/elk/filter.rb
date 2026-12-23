require 'json'

# Only allow route templates from the API contract. Never accept raw request paths.
def valid_route(route)
  %w[
    UNMATCHED
    /api/v1/accounts/me
    /api/v1/accounts/me/transactions
    /api/v1/admin/data/imports
    /api/v1/admin/data/imports/{importId}
    /api/v1/admin/plants
    /api/v1/admin/plants/{plantId}
    /api/v1/admin/plants/{plantId}/issuance
    /api/v1/admin/plants/{plantId}/photo
    /api/v1/admin/plants/{plantId}/trading-status
    /api/v1/admin/plants/{plantId}/valuations
    /api/v1/admin/reconciliation
    /api/v1/admin/settlement-runs/{runId}
    /api/v1/admin/settlements/{plantId}/{month}/runs
    /api/v1/ai/search
    /api/v1/csrf
    /api/v1/dividends
    /api/v1/dividends/{dividendId}
    /api/v1/market/rec
    /api/v1/market/smp
    /api/v1/members
    /api/v1/members/me
    /api/v1/passkeys
    /api/v1/passkeys/login/options
    /api/v1/passkeys/login/verify
    /api/v1/passkeys/registration/options
    /api/v1/passkeys/registration/verify
    /api/v1/passkeys/{id}
    /api/v1/plants
    /api/v1/plants/{plantId}
    /api/v1/plants/{plantId}/analysis
    /api/v1/plants/{plantId}/generation
    /api/v1/plants/{plantId}/photo
    /api/v1/plants/{plantId}/prices
    /api/v1/plants/{plantId}/revenue
    /api/v1/plants/{plantId}/simulation
    /api/v1/portfolio
    /api/v1/portfolio/holdings
    /api/v1/sessions
    /api/v1/sessions/current
    /api/v1/trades
  ].include?(route)
end

def valid_operation(data)
  fields = %w[duration_ms event_id operation outcome trace_id]
  return false unless data['event_id'].is_a?(String) && /\A[a-f0-9]{32}\z/.match?(data['event_id'])
  case data['operation']
  when 'BUY', 'REDEEM'
    locks = data['lock_query_ms']
    data.keys.sort == (fields + ['lock_query_ms']).sort &&
      locks.is_a?(Integer) && locks.between?(0, data['duration_ms']) &&
      %w[COMMITTED REPLAYED REJECTED FAILED].include?(data['outcome'])
  when 'FORECAST', 'ANALYSIS', 'RISK', 'SEARCH'
    data.keys.sort == fields &&
      %w[SUCCESS FAILED TIMEOUT INVALID_RESPONSE HTTP_ERROR IO_ERROR INTERRUPTED].include?(data['outcome'])
  when 'SETTLEMENT'
    data.keys.sort == fields &&
      %w[COMPLETED NO_DIVIDEND WAITING_INPUTS START_FAILED RECONCILIATION_FAILED EXECUTION_FAILED ERROR].include?(data['outcome'])
  else
    false
  end
end

def filter(event)
  raw = event.get('message')
  return [] unless raw.is_a?(String) && raw.bytesize <= 512
  data = JSON.parse(raw)
  return [] unless data.is_a?(Hash)
  return [] unless data['trace_id'].is_a?(String) && /\A[a-f0-9]{32}\z/.match?(data['trace_id'])
  return [] unless data['duration_ms'].is_a?(Integer) && data['duration_ms'].between?(0, 86400000)
  spring = data.keys.sort == %w[duration_ms event_id exception method route source status trace_id]
  if spring
    return [] unless data['source'] == 'spring' && valid_route(data['route'])
    return [] unless data['event_id'].is_a?(String) && /\A[a-f0-9]{32}\z/.match?(data['event_id'])
    return [] unless data['exception'].is_a?(String) && /\A[A-Za-z][A-Za-z0-9_]{0,95}\z/.match?(data['exception'])
  end
  if spring || data.keys.sort == %w[duration_ms method status trace_id]
    return [] unless %w[GET POST PUT PATCH DELETE HEAD OPTIONS OTHER].include?(data['method'])
    return [] unless data['status'].is_a?(Integer) && data['status'].between?(100, 599)
  elsif !valid_operation(data)
    return []
  end
  data['source'] ||= if data['method']
                       'edge'
                     elsif data['operation'] == 'SETTLEMENT'
                       'batch'
                     else
                       'operation'
                     end
  result = LogStash::Event.new(data)
  result.set('[@metadata][doc_id]', data['event_id'] || data['trace_id'])
  [result]
rescue JSON::ParserError
  []
end
