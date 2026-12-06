package io.github.reqhelme.core.exception;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;

/** Serialization or deserialization of a body failed, or no converter was eligible. */
public class ConversionException extends ReqHelmeException {

    /** Conversion direction. */
    public enum Direction {
        SERIALIZE, DESERIALIZE
    }

    private final Direction direction;

    public ConversionException(Direction direction, String message, Throwable cause) {
        this(direction, message, cause, null);
    }

    public ConversionException(Direction direction, String message, Throwable cause, String requestId) {
        super(message, cause, requestId,
                direction == Direction.SERIALIZE ? ExecutionPhase.SERIALIZE : ExecutionPhase.READ_BODY,
                direction == Direction.SERIALIZE ? RemoteOutcome.NOT_SENT : RemoteOutcome.UNKNOWN);
        this.direction = direction;
    }

    public Direction getDirection() {
        return direction;
    }
}
