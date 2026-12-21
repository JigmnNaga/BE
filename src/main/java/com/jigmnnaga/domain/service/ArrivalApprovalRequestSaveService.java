package com.jigmnnaga.domain.service;

import com.jigmnnaga.domain.entity.ArrivalApprovalRequest;
import com.jigmnnaga.domain.repository.ArrivalApprovalRequestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ArrivalApprovalRequestSaveService {

    private final ArrivalApprovalRequestRepository arrivalApprovalRequestRepository;

    public ArrivalApprovalRequest save(ArrivalApprovalRequest request) {
        return arrivalApprovalRequestRepository.save(request);
    }
}
