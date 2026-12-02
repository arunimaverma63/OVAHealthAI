package com.example.OVAHealthAI.service;

import com.example.OVAHealthAI.entity.Scan;
import com.example.OVAHealthAI.entity.User;
import com.example.OVAHealthAI.repo.ScanRepository;
import com.example.OVAHealthAI.repo.UserRepo;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;

import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.*;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class ScanService {

    @Autowired
    private RestTemplate restTemplate;

    @Autowired
    private ScanRepository repository;

    @Autowired
    private UserRepo userRepo;

    @Autowired
    private ReportService reportService;

    @Autowired
    private EmailService emailService;

    public Scan getScanById(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new RuntimeException("Scan not found with ID: " + id));
    }

    public Map<String, Object> uploadImage(MultipartFile file, String username) throws IOException {

        // 1. validation
        if (file.isEmpty()) {
            throw new RuntimeException("File is empty");
        }

        String type = file.getContentType();

        if (type == null || (!type.equals("image/jpeg") && !type.equals("image/png"))) {
            throw new RuntimeException("Only PNG/JPEG allowed");
        }

        // 2. generate unique filename
        String fileName = UUID.randomUUID() + "_" + file.getOriginalFilename();

        // 3. create uploads folder
        Path uploadPath = Paths.get("uploads");
        if (!Files.exists(uploadPath)) {
            Files.createDirectories(uploadPath);
        }

        // 4. save image
        Path filePath = uploadPath.resolve(fileName);
        Files.write(filePath, file.getBytes());

        // 5. resolve user if logged in
        User currentUser = null;
        if (username != null && !username.isBlank()) {
            currentUser = userRepo.findFirstByUsernameOrderByIdenDesc(username).orElse(null);
        }

        // 6. save DB
        Scan scan = new Scan();
        scan.setImagePath(filePath.toString());
        scan.setStatus("PROCESSING");
        scan.setUser(currentUser);

        repository.save(scan);

        // =========================================
        // CALL FASTAPI, UPDATE DB & AUTO-EMAIL PDF
        // =========================================
        try {
            String fastApiUrl = "http://127.0.0.1:8000/predict-usg";

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.MULTIPART_FORM_DATA);

            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("file", new FileSystemResource(filePath));

            HttpEntity<MultiValueMap<String, Object>> requestEntity =
                    new HttpEntity<>(body, headers);

            ResponseEntity<Map> response =
                    restTemplate.postForEntity(fastApiUrl, requestEntity, Map.class);

            Map<String, Object> aiResult = new HashMap<>(response.getBody());

            scan.setStatus("COMPLETED");
            scan.setPrediction(aiResult.get("prediction").toString());
            scan.setConfidence(Double.parseDouble(aiResult.get("confidence").toString()));

            if (aiResult.containsKey("explanation") && aiResult.get("explanation") != null) {
                scan.setReport(aiResult.get("explanation").toString());
            }

            repository.save(scan);

            // Include scanId in response for frontend reference
            aiResult.put("scanId", scan.getId());

            // Automatically email PDF report if user has an email
            if (currentUser != null && currentUser.getEmail() != null && !currentUser.getEmail().isBlank()) {
                byte[] pdfBytes = reportService.generateReport(scan);
                emailService.sendScanReportAsync(
                        currentUser.getEmail(),
                        currentUser.getUsername(),
                        scan,
                        pdfBytes
                );
                aiResult.put("emailQueued", true);
                aiResult.put("emailedTo", currentUser.getEmail());
            } else {
                aiResult.put("emailQueued", false);
            }

            return aiResult;

        } catch (Exception e) {
            scan.setStatus("FAILED");
            scan.setReport("AI analysis failed: " + e.getMessage());
            repository.save(scan);
            throw new RuntimeException("AI service error: " + e.getMessage(), e);
        }
    }

    public void emailScanReport(Long scanId, String username, String overrideEmail) {
        Scan scan = getScanById(scanId);

        String targetEmail = overrideEmail;
        String patientName = username;

        if ((targetEmail == null || targetEmail.isBlank()) && scan.getUser() != null) {
            targetEmail = scan.getUser().getEmail();
            patientName = scan.getUser().getUsername();
        }

        if ((targetEmail == null || targetEmail.isBlank()) && username != null && !username.isBlank()) {
            User user = userRepo.findFirstByUsernameOrderByIdenDesc(username)
                    .orElseThrow(() -> new RuntimeException("User not found: " + username));
            targetEmail = user.getEmail();
            patientName = user.getUsername();
        }

        if (targetEmail == null || targetEmail.isBlank()) {
            throw new RuntimeException("No email address found for this user or scan.");
        }

        byte[] pdfBytes = reportService.generateReport(scan);
        emailService.sendScanReportNow(targetEmail, patientName, scan, pdfBytes);
    }

    public Map<String, Object> predictClinical(Map<String, Object> params) {
        try {
            String fastApiUrl = "http://127.0.0.1:8000/predict-clinical";

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("age", params.get("age"));
            body.add("weight", params.get("weight"));
            body.add("bmi", params.get("bmi"));
            body.add("cycle_length", params.get("cycle_length"));

            HttpEntity<MultiValueMap<String, Object>> requestEntity =
                    new HttpEntity<>(body, headers);

            ResponseEntity<Map> response =
                    restTemplate.postForEntity(fastApiUrl, requestEntity, Map.class);

            Map<String, Object> aiResult = response.getBody();

            Scan scan = new Scan();
            scan.setImagePath(null);
            scan.setStatus("COMPLETED");
            scan.setPrediction(aiResult.get("prediction").toString());
            scan.setConfidence(Double.parseDouble(aiResult.get("confidence").toString()));

            String age = params.get("age") != null ? params.get("age").toString() : "N/A";
            String weight = params.get("weight") != null ? params.get("weight").toString() : "N/A";
            String bmi = params.get("bmi") != null ? params.get("bmi").toString() : "N/A";
            String cycleLength = params.get("cycle_length") != null ? params.get("cycle_length").toString() : "N/A";
            String reportText = String.format(
                    "Clinical Parameter Analysis. Patient Age: %s years. Weight: %s kg. BMI: %s. Cycle Length: %s days. Prediction result indicates %s with a confidence level of %s%%.",
                    age, weight, bmi, cycleLength, scan.getPrediction(), scan.getConfidence()
            );
            scan.setReport(reportText);

            repository.save(scan);
            return aiResult;

        } catch (Exception e) {
            throw new RuntimeException("AI service error: " + e.getMessage(), e);
        }
    }

    public java.util.List<Scan> getAllScans() {
        return repository.findAll();
    }
}