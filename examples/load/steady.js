// Steady traffic through the demo service. Start both example apps first.
//   k6 run load/steady.js                      basic GETs
//   k6 run -e SCENARIO=dedup load/steady.js    identical concurrent GETs (deduplication)
//   k6 run -e SCENARIO=cache load/steady.js    cache-first reads
import http from 'k6/http';
import { check } from 'k6';

const DEMO = __ENV.DEMO || 'http://localhost:8080';
const PATHS = {
    basic: '/demo/basic/customers/1',
    dedup: '/demo/cache/deduplicate',
    cache: '/demo/cache/first',
};
const path = PATHS[__ENV.SCENARIO || 'basic'];

export const options = {
    scenarios: {
        steady: { executor: 'constant-arrival-rate', rate: 200, timeUnit: '1s', duration: '1m',
                  preAllocatedVUs: 50, maxVUs: 400 },
    },
    thresholds: { http_req_failed: ['rate<0.01'], http_req_duration: ['p(95)<500', 'p(99)<1000'] },
};

export default function () {
    const res = http.get(DEMO + path);
    check(res, { 'status 200': (r) => r.status === 200 });
}
