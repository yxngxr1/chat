# Read the manifests produced by helm template, without a live Kubernetes API.
require 'yaml'

release, profile, auth = ARGV
resources = STDIN.read.split(/^---\s*$/).map do |document|
  resource = YAML.safe_load(document)
  [[resource['kind'], resource.dig('metadata', 'name')], resource] if resource
end.compact.to_h

def check(condition, message)
  abort "Gateway chart: #{message}" unless condition
end

test = %w[test oidc].include?(profile)
name = "#{release}-gateway"
deployment = resources.fetch(['Deployment', name]).fetch('spec')
container = deployment.dig('template', 'spec', 'containers').first
env = container.fetch('env').to_h { |v| [v['name'], v['value']] }
check(deployment['replicas'] == (test ? 2 : 1), 'gateway replicas')
check(env['CHAT_URI'] == "http://#{release}-api:8080", 'Chat Service URL')
enabled = test && auth == '1'
chat = resources.fetch(['Deployment', "#{release}-api"]).fetch('spec')
publisher = chat.dig('template', 'spec', 'containers', 0, 'env').select { |v| v['name'].start_with?('CHAT_PUBLISHER_') }
if profile == 'oidc'
  settings = publisher.to_h { |v| [v['name'], v] }
  check(chat['replicas'] == 1, 'one publisher')
  check(settings['CHAT_PUBLISHER_HOST']['value'] == "#{release}-redis", 'publisher host')
  check(settings['CHAT_PUBLISHER_PASSWORD'].dig('valueFrom', 'secretKeyRef', 'name') == "#{release}-redis", 'publisher secret')
else
  check(publisher.empty?, 'unexpected publisher')
end
check(env['EVENTS_URI'] == (enabled ? "ws://#{release}-delivery:8080" : nil), 'Delivery URL')
%w[Service Deployment].each do |kind|
  check(!resources.key?([kind, "#{release}-echo"]), 'echo must not receive bearer tokens')
  %w[delivery redis].each do |component|
    check(resources.key?([kind, "#{release}-#{component}"]) == enabled, "unexpected #{component} #{kind}")
  end
end
if enabled
  delivery = resources.fetch(['Deployment', "#{release}-delivery"]).fetch('spec')
  check(delivery['replicas'] == 2, 'Delivery replicas')
  vars = delivery.dig('template', 'spec', 'containers', 0, 'env').to_h { |v| [v['name'], v] }
  check(vars['EVENTS_ORIGIN']['value'] == env['EVENTS_ORIGIN'], 'Delivery Origin')
  check(settings['CHAT_PUBLISHER_ENVIRONMENT']['value'] == vars['CHANNEL_ENV']['value'], 'publisher channel') if profile == 'oidc'
  check(vars['REDIS_PASSWORD'].dig('valueFrom', 'secretKeyRef', 'name') == "#{release}-redis", 'Redis secret')
end
%w[startup readiness liveness].each do |probe|
  path = probe == 'readiness' ? 'readiness' : 'liveness'
  check(container.dig("#{probe}Probe", 'httpGet') == {'port' => 8080, 'path' => "/actuator/health/#{path}"}, probe)
end

app = {'/' => 'web', '/api' => 'gateway', '/v3/api-docs' => 'gateway',
       '/ws' => 'api', '/ws/events' => 'gateway'}
expected = {release => [nil, app], "#{release}-tls" => ['chat.localhost', app]}
expected["#{release}-keycloak"] = ['auth.localhost', {'/' => 'keycloak'}] if auth == '1'
ingresses = resources.select { |(kind, _), _| kind == 'Ingress' }
check(ingresses.size == expected.size, 'unexpected ingress count')
expected.each do |id, (host, paths)|
  ingress = ingresses.fetch(['Ingress', id])
  entry = ingress.dig('metadata', 'annotations', 'traefik.ingress.kubernetes.io/router.entrypoints')
  check(entry == (host ? 'websecure' : 'web'), "entry point for #{id}")
  check(ingress.dig('spec', 'tls', 0, 'hosts') == [host], "TLS for #{id}") if host
  rules = ingress.dig('spec', 'rules')
  check(rules.size == 1 && rules.first['host'] == host, "host for #{id}")
  routes = rules.first.dig('http', 'paths')
  check(routes.size == paths.size, "paths for #{id}")
  routes.each do |route|
    path = route['path']
    service = route.dig('backend', 'service')
    target = "#{release}-#{paths.fetch(path)}"
    check(route['pathType'] == 'Prefix' && service['name'] == target, "#{id} #{path} backend")
    ports = resources.fetch(['Service', target]).dig('spec', 'ports')
    check(ports.any? { |port| port['port'] == service.dig('port', 'number') }, "#{id} #{path} port")
  end
end
