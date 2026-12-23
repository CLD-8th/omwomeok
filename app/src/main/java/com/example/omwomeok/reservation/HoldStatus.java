package com.example.omwomeok.reservation;

public enum HoldStatus {
    /** 임시로 잡은 상태 (확정 전). 5분이 지나면 스케줄러가 지우고 자리를 되돌림. */
    HELD,
    /** 예약으로 확정됨. 이후에는 만료 처리 대상이 아님. */
    CONFIRMED
}
