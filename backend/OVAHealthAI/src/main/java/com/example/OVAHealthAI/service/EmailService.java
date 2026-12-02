package com.example.OVAHealthAI.service;

import com.example.OVAHealthAI.entity.Scan;
import com.example.OVAHealthAI.repo.ScanRepository;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class EmailService {

    @Autowired(required = false)
    private JavaMailSender mailSender;

    @Autowired
    private ScanRepository scanRepository;

    @Value("${spring.mail.username:}")
    private String fromEmail;

    /**
     * Sends the generated ultrasound PDF report asynchronously to the patient's email.
     */
    @Async
    public void sendScanReportAsync(String toEmail, String patientName, Scan scan, byte[] pdfBytes) {
        sendScanReportInternal(toEmail, patientName, scan, pdfBytes);
    }

    /**
     * Synchronous helper for manual resend endpoints so errors can be reported to the caller.
     */
    public void sendScanReportNow(String toEmail, String patientName, Scan scan, byte[] pdfBytes) {
        sendScanReportInternal(toEmail, patientName, scan, pdfBytes);
    }

    private void sendScanReportInternal(String toEmail, String patientName, Scan scan, byte[] pdfBytes) {
        if (mailSender == null || fromEmail == null || fromEmail.isBlank()) {
            System.out.println("Skipping email delivery: SMTP credentials (MAIL_USERNAME/MAIL_PASSWORD) are not configured.");
            return;
        }
        if (toEmail == null || toEmail.isBlank()) {
            System.out.println("Skipping email delivery: Recipient email is missing for scan ID " + scan.getId());
            return;
        }

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(fromEmail);
            helper.setTo(toEmail);
            helper.setSubject("OVAHealth AI — Your Ultrasound Diagnostic Report (PCOS-" + scan.getId() + ")");

            String confidenceStr = scan.getConfidence() != null
                    ? String.format("%.1f%%", scan.getConfidence())
                    : "N/A";

            String displayName = (patientName != null && !patientName.isBlank()) ? patientName : "Patient";

            String htmlBody = """
                    <div style="font-family: Arial, sans-serif; color: #333; max-width: 600px; margin: auto; padding: 20px; border: 1px solid #e5e7eb; border-radius: 12px;">
                        <h2 style="color: #6200EE; margin-bottom: 4px;">OVAHealth AI Diagnostic Report</h2>
                        <p style="font-size: 13px; color: #666; margin-top: 0;">Automated Ultrasound Analysis Summary</p>
                        <hr style="border: none; border-top: 1px solid #eee; margin: 16px 0;" />
                        <p>Hello <strong>%s</strong>,</p>
                        <p>Your recent ultrasound scan analysis is complete. Please find your official PDF diagnostic report attached to this email.</p>
                        <div style="background: #f9fafb; padding: 14px; border-radius: 8px; margin: 16px 0;">
                            <p style="margin: 4px 0;"><strong>Scan ID:</strong> PCOS-%d</p>
                            <p style="margin: 4px 0;"><strong>Prediction:</strong> %s</p>
                            <p style="margin: 4px 0;"><strong>Confidence Score:</strong> %s</p>
                        </div>
                        <p style="font-size: 12px; color: #777;">
                            <em>Disclaimer: This AI-generated report is for informational purposes only and does not replace professional medical advice. Please review this PDF with your gynecologist or endocrinologist.</em>
                        </p>
                    </div>
                    """.formatted(displayName, scan.getId(), scan.getPrediction(), confidenceStr);

            helper.setText(htmlBody, true);
            helper.addAttachment(
                    "PCOS-Report-" + scan.getId() + ".pdf",
                    new ByteArrayResource(pdfBytes)
            );

            mailSender.send(message);

            scan.setEmailSent(true);
            scan.setEmailSentAt(LocalDateTime.now());
            scanRepository.save(scan);

            System.out.println("PDF report emailed successfully to " + toEmail + " for scan PCOS-" + scan.getId());
        } catch (Exception e) {
            System.err.println("Failed to send scan report email: " + e.getMessage());
            throw new RuntimeException("Failed to send report email: " + e.getMessage(), e);
        }
    }
}