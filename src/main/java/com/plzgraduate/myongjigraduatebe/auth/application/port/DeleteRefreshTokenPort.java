package com.plzgraduate.myongjigraduatebe.auth.application.port;

public interface DeleteRefreshTokenPort {

    void deleteAllByUserId(Long userId);
}
