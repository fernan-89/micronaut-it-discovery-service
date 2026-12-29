package com.thinklab.infrastructure.adapter.in.web.handler;

import com.thinklab.domain.exception.PromotionValidationException;
import com.thinklab.kit.domain.BusinessException;
import com.thinklab.kit.web.ProblemExtension;
import jakarta.inject.Singleton;

import java.util.Map;

/** Adds the violations the asset registry reported (ADR-032) to the problem document, as the {@code violations} member. */
@Singleton
public class ViolationsProblemExtension implements ProblemExtension {

    @Override
    public Map<String, Object> membersFor(BusinessException exception) {
        return exception instanceof PromotionValidationException invalid ? Map.of("violations", invalid.getViolations()) : Map.of();
    }
}
