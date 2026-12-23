package com.example.omwomeok.reservation;

public enum ReservationStatus {
    CONFIRMED,
    CANCELED,
    /** 사장이 방문 완료로 처리 (FR-11). */
    VISITED,
    /** 사장이 노쇼로 처리 (FR-11). */
    NO_SHOW
}
