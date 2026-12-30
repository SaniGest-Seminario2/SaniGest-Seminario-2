package com.sanigest.architecture.untidy.service;

import org.springframework.transaction.annotation.Transactional;

public class AnnotatedFacade {
    @Transactional
    public void save() {}
}
