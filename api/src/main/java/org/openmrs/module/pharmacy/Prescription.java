package org.openmrs.module.pharmacy;

public class Prescription {

    private Integer prescriptionId;
    private Integer patientId;
    private Integer drugId;
    private Integer quantity;
    private String status;
    private Drug drug;

    public Integer getPrescriptionId() {
        return prescriptionId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}