package com.yeogong.demo.admin.dto;

public class AdminMonthlyRawDto {

    private final Long creatorId;
    private final String creatorEmail;
    private final String creatorPhone;
    private final String creatorNickName;
    private final Long performanceId;
    private final String performanceTitle;
    private final Long paymentAmount;
    private final Long cancelAmount;

    public AdminMonthlyRawDto(Long creatorId, String creatorEmail, String creatorPhone,
                               String creatorNickName, Long performanceId, String performanceTitle,
                               Long paymentAmount, Long cancelAmount) {
        this.creatorId = creatorId;
        this.creatorEmail = creatorEmail;
        this.creatorPhone = creatorPhone;
        this.creatorNickName = creatorNickName;
        this.performanceId = performanceId;
        this.performanceTitle = performanceTitle;
        this.paymentAmount = paymentAmount;
        this.cancelAmount = cancelAmount;
    }

    public Long getCreatorId()        { return creatorId; }
    public String getCreatorEmail()   { return creatorEmail; }
    public String getCreatorPhone()   { return creatorPhone; }
    public String getCreatorNickName(){ return creatorNickName; }
    public Long getPerformanceId()    { return performanceId; }
    public String getPerformanceTitle(){ return performanceTitle; }
    public Long getPaymentAmount()    { return paymentAmount; }
    public Long getCancelAmount()     { return cancelAmount; }
}
