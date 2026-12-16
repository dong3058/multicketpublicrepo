package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.config.batch.AbstractIdSkipListener;
import org.springframework.stereotype.Component;

/** 해외 공연 묶음 재계산 Worker Step 전용 SkipListener — 실패한 묶음 id를 남긴다. */
@Component
public class OverseaGroupRefreshSkipListener extends AbstractIdSkipListener<OverseaGroupRef, OverseaGroupRefreshItem> {

    public OverseaGroupRefreshSkipListener() {
        super("OverseaGroupRefresh");
    }

    @Override
    protected Object describeReadItem(OverseaGroupRef group) {
        return "groupId=" + group.id() + ", groupKey=" + group.groupKey();
    }

    @Override
    protected Object describeWriteItem(OverseaGroupRefreshItem item) {
        return "groupId=" + item.groupId();
    }
}
