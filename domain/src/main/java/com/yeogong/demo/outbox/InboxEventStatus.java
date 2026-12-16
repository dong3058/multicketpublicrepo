package com.yeogong.demo.outbox;

// failed_event를 흡수하면서 기존 RECEIVED/DONE 2단계에 FAILED/IGNORED를 추가했다.
//   RECEIVED - 처리 중(최초 수신 또는 재전달로 재시도 중) - "아직 완료되지 않음"을 뜻하므로 이
//              상태에서는 항상 처리를 진행해도 된다(진짜 중복 실행 방지는 DONE에만 걸린다 —
//              InboxEventRepository의 원자적 upsert 참고).
//   DONE     - 처리 성공. 종결 상태.
//   FAILED   - 처리 시도가 실패했다(재시도 소진 여부와 무관하게, 실패할 때마다 이 상태로 갱신된다 —
//              이후 재전달되면 RECEIVED와 동일하게 재처리가 허용되고, 성공하면 DONE으로 덮어써진다).
//              재시도가 전부 소진되고도 이 상태로 남아 있으면 관리자 확인이 필요한 건이다.
//   IGNORED  - 관리자가 실패를 확인만 하고 재실행하지 않기로 한 종결 상태(옛 FailedEventStatus.
//              COMPLETE에 대응). FAILED에서만 전이 가능하다.
public enum InboxEventStatus {
    RECEIVED, DONE, FAILED, IGNORED
}
