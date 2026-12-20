.PHONY: local-up local-tls local-auth local-auth-smoke local-gateway-smoke local-delivery-smoke local-smoke contracts-update contracts-check
local-up:
	bash deploy/local-up.sh

local-auth:
	bash deploy/local-auth.sh

local-tls:
	bash deploy/local-tls.sh

local-gateway-smoke:
	bash deploy/gateway-smoke.sh

local-delivery-smoke: local-gateway-smoke
	bash deploy/auth-smoke.sh --delivery

local-auth-smoke:
	bash deploy/auth-smoke.sh

local-smoke:
	bash deploy/local-smoke.sh

contracts-update:
	node backend/contracts/tools/generate.mjs update

contracts-check:
	npm ci --prefix backend/contracts --ignore-scripts --prefer-offline --replace-registry-host=never --no-audit --no-fund
	node backend/contracts/tools/generate.mjs check
