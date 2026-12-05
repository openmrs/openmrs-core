package org.openmrs.module.pharmacy;

import java.util.List;

public interface DispenseService {

    List<Prescription> getAllPrescriptions();

    Prescription dispensePrescription(Integer prescriptionId);
}