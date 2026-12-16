package com.yeogong.demo.admin.port;

import com.yeogong.demo.admin.dto.*;
import java.util.List;

/** admin 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.admin.adapter.AdminPersistenceAdapter}가 맡는다. */
public interface AdminPort {

    AdminDashboardResponse getDashboard();

    AdminMemberListResponse getMemberList(AdminMemberListRequest request);

    AdminOrderListResponse getMemberOrderList(AdminOrderListRequest request);

    List<AdminMonthlyRawDto> getMonthlyRevenue(int year, int month);

    AdminPerformanceListResponse getPerformanceList(AdminPerformanceListRequest request);
}
