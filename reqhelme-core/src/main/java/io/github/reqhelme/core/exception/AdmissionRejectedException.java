package io.github.reqhelme.core.exception;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;

/** Local overload protection rejected the request before it was sent. Never counts as a downstream failure. */
public class AdmissionRejectedException extends ReqHelmeException {

    private final String limiterName;

    public AdmissionRejectedException(String limiterName, String detail, String requestId) {
        super("Admission rejected by limiter '" + limiterName + "': " + detail, null, requestId,
                ExecutionPhase.ADMISSION, RemoteOutcome.NOT_SENT);
        this.limiterName = limiterName;
    }

    public String getLimiterName() {
        return limiterName;
    }
}
