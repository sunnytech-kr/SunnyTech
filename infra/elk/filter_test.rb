require_relative 'filter'

module LogStash
  Event = Struct.new(:fields) do
    attr_reader :doc_id
    def set(key, value)
      raise unless key == "[@metadata][doc_id]"
      @doc_id = value
    end
    def get(key)
      fields[key]
    end
  end
end

def ingest(raw)
  filter(LogStash::Event.new({'message' => raw, 'host' => 'private'}))
end

safe = {'trace_id' => 'a' * 32, 'method' => 'GET', 'status' => 200, 'duration_ms' => 12}
raise unless ingest(safe.to_json).map(&:fields) == [safe.merge('source' => 'edge')]
bad = ['not JSON', '[]', '{}', 'x' * 513]
{'method' => 'Bearer secret', 'trace_id' => 'secret', 'status' => 999,
 'duration_ms' => -1, 'password' => 'secret', 'url' => '?token=secret',
 'authorization' => 'Bearer secret', 'body' => 'secret'}.each do |key, value|
  bad << safe.merge(key => value).to_json
end
bad.each { |raw| raise 'unsafe event accepted' unless ingest(raw).empty? }
puts "PASS: valid event rebuilt, #{bad.size} invalid events dropped"
ai = {'trace_id' => safe['trace_id'], 'event_id' => 'b' * 32, 'operation' => 'RISK',
      'outcome' => 'TIMEOUT', 'duration_ms' => 15}
trade = ai.merge('operation' => 'BUY', 'outcome' => 'COMMITTED', 'lock_query_ms' => 10)
batch = ai.merge('operation' => 'SETTLEMENT', 'outcome' => 'WAITING_INPUTS')
[ai, trade, batch, trade.merge('operation' => 'REDEEM', 'outcome' => 'REPLAYED')].each do |data|
  result = ingest(data.to_json).fetch(0)
  raise unless result.fields == data.merge('source' => (data == batch ? 'batch' : 'operation')) && result.doc_id == data['event_id']
  raise unless ingest(data.merge('account' => 'secret').to_json).empty?
end
raise unless ingest(safe.to_json).first.doc_id == safe['trace_id']
[ai.merge('outcome' => 'secret'), trade.merge('lock_query_ms' => 16),
 batch.merge('outcome' => 'COMMITTED'), ai.merge('event_id' => 'secret')].each do |bad_event|
  raise unless ingest(bad_event.to_json).empty?
end
puts 'PASS: operation schemas, document IDs and restricted fields'

spring = safe.merge('source' => 'spring', 'event_id' => 'd' * 32,
                    'exception' => 'IllegalStateException', 'route' => '/api/v1/plants/{plantId}')
routes = JSON.parse(File.read(File.expand_path('../../docs/openapi.yaml', __dir__))).fetch('paths').keys
(routes + ['UNMATCHED']).each do |route|
  input = spring.merge('route' => route)
  record = ingest(input.to_json).fetch(0)
  raise unless record.fields == input && record.doc_id == input['event_id']
end
['/api/v1/plants/123', '/api/v1/plants/123/photo', '/api/v1/admin/plants/123/photo',
 '/api/v1/plants/{plantId}/photo?token=abc', '/api/v1/plants?token=abc', '/api/v1/members/alice', nil].each do |url|
  raise unless ingest(spring.merge('route' => url).to_json).empty?
end
[{'source' => 'edge'}, {'exception' => 'message: secret'}, {'stack' => 'secret'},
 {'event_id' => 'invalid'}, {'status' => 601}].each do |fields|
  raise unless ingest(spring.merge(fields).to_json).empty?
end
puts "PASS: #{routes.size} contract routes, exception metadata and separate Spring/edge IDs"
