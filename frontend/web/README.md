# Chat web

## Генерация HTTP-клиента

Из `frontend/web/` запустите OpenAPI Generator CLI версии 7.12.0 с [общим снимком OpenAPI](../../backend/contracts/openapi.json).

```bash
openapi-generator-cli generate -i ../../backend/contracts/openapi.json -g typescript-angular -o src/app/api
```

Версия генератора закреплена в [openapitools.json](openapitools.json). Для генерации из снимка запускать Spring не требуется.
