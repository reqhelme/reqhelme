// Failure storm: slow and failing downstream calls under load. Expect mapped 503s, fast failures once
// the circuit opens, and recovery after the load drops. Watch /reqhelme and the JVM (threads, heap).
import http from 'k6/http';
import { check } from 'k6';

const DEMO = __ENV.DEMO || 'http://localhost:8080';

export const options = {
    scenarios: {
        timeouts: { executor: 'constant-arrival-rate', exec: 'timeouts', rate: 50, timeUnit: '1s',
                    duration: '1m', preAllocatedVUs: 50, maxVUs: 300 },
        breaker: { executor: 'constant-arrival-rate', exec: 'breaker', rate: 5, timeUnit: '1s',
                   duration: '1m', preAllocatedVUs: 10, maxVUs: 50 },
        recovery: { executor: 'constant-arrival-rate', exec: 'healthy', rate: 100, timeUnit: '1s',
                    startTime: '1m', duration: '30s', preAllocatedVUs: 20, maxVUs: 200 },
    },
};

export function timeouts() {
    const res = http.get(DEMO + '/demo/timeouts/deadline?delayMs=2000&timeoutMs=300');
    check(res, { 'deadline mapped to 503': (r) => r.status === 503 });
}

export function breaker() {
    const res = http.get(DEMO + '/demo/resilience/circuit-breaker?calls=5');
    check(res, { 'answered': (r) => r.status === 200 });
}

export function healthy() {
    const res = http.get(DEMO + '/demo/basic/customers/1');
    check(res, { 'recovered': (r) => r.status === 200 });
}
