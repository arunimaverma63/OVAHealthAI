package com.example.OVAHealthAI.repo;

import com.example.OVAHealthAI.entity.Scan;
import com.example.OVAHealthAI.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ScanRepository extends JpaRepository<Scan, Long> {
    List<Scan> findByUserOrderByTimestampDesc(User user);
}