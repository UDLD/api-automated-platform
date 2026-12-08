package com.apiflow;

import org.springframework.data.jpa.repository.JpaRepository;

public interface Audits extends JpaRepository<Audit, Long> {}
