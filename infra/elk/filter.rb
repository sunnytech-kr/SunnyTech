require 'json'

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
  if data.keys.sort == %w[duration_ms method status trace_id]
    return [] unless %w[GET POST PUT PATCH DELETE HEAD OPTIONS OTHER].include?(data['method'])
    return [] unless data['status'].is_a?(Integer) && data['status'].between?(100, 599)
  elsif !valid_operation(data)
    return []
  end
  result = LogStash::Event.new(data)
  result.set('[@metadata][doc_id]', data['event_id'] || data['trace_id'])
  [result]
rescue JSON::ParserError
  []
end
