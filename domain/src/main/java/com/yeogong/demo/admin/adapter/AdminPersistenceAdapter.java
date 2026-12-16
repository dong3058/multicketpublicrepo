package com.yeogong.demo.admin.adapter;

import com.yeogong.demo.admin.dto.*;
import com.yeogong.demo.admin.port.AdminPort;
import com.yeogong.demo.admin.repository.AdminRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link AdminPort}의 JPA/QueryDSL 구현 — {@link AdminRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class AdminPersistenceAdapter implements AdminPort {

    private final AdminRepository adminRepository;

    @Override
    public AdminDashboardResponse getDashboard() {
        return adminRepository.getDashboard();
    }

    @Override
    public AdminMemberListResponse getMemberList(AdminMemberListRequest request) {
        return adminRepository.getMemberList(request);
    }

    @Override
    public AdminOrderListResponse getMemberOrderList(AdminOrderListRequest request) {
        return adminRepository.getMemberOrderList(request);
    }

    @Override
    public List<AdminMonthlyRawDto> getMonthlyRevenue(int year, int month) {
        return adminRepository.getMonthlyRevenue(year, month);
    }

    @Override
    public AdminPerformanceListResponse getPerformanceList(AdminPerformanceListRequest request) {
        return adminRepository.getPerformanceList(request);
    }
}
