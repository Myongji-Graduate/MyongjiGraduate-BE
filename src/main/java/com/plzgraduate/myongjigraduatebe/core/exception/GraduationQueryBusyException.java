package com.plzgraduate.myongjigraduatebe.core.exception;

public final class GraduationQueryBusyException extends RuntimeException {
    public GraduationQueryBusyException() {
        super(ErrorCode.GRADUATION_QUERY_BUSY.name(), null, false, false);
    }
}
