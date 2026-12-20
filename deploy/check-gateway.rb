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

test = profile == 'test'
name = "#{release}-gateway"
deployment = resources.fetch(['Deployment', name]).fetch('spec')
container = deployment.dig('template', 'spec', 'containers').first
env = container.fetch('env').to_h { |v| [v['name'], v['value']] }
check(deployment['replicas'] == (test ? 2 : 1), 'gateway replicas')
check(env['CHAT_URI'] == "http://#{release}-api:8080", 'Chat Service URL')
check(env['EVENTS_URI'] == (test ? "ws://#{release}-echo:8080" : nil), 'echo URL')
%w[Service Deployment].each do |kind|
  check(resources.key?([kind, "#{release}-echo"]) == test, "unexpected echo #{kind}")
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
