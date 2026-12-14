.PHONY: local-up local-auth local-smoke contracts-update contracts-check
local-up:
	bash deploy/local-up.sh

local-auth:
	bash deploy/local-auth.sh

local-smoke:
	bash deploy/local-smoke.sh

contracts-update:
	node backend/contracts/tools/generate.mjs update

contracts-check:
	npm ci --prefix backend/contracts --ignore-scripts --prefer-offline --replace-registry-host=never --no-audit --no-fund
	node backend/contracts/tools/generate.mjs check
