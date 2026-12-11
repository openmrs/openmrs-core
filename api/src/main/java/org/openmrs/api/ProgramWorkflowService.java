/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.openmrs.Cohort;
import org.openmrs.Concept;
import org.openmrs.ConceptStateConversion;
import org.openmrs.Patient;
import org.openmrs.PatientProgram;
import org.openmrs.PatientProgramAttribute;
import org.openmrs.PatientState;
import org.openmrs.Program;
import org.openmrs.ProgramAttributeType;
import org.openmrs.ProgramWorkflow;
import org.openmrs.ProgramWorkflowState;
import org.openmrs.api.db.ProgramWorkflowDAO;
import org.openmrs.util.PrivilegeConstants;
import org.springframework.security.access.prepost.PostAuthorize;
import org.springframework.security.access.prepost.PostFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;

/**
 * Contains methods pertaining to management of Programs, ProgramWorkflows, ProgramWorkflowStates,
 * PatientPrograms, PatientStates, and ConceptStateConversions Use:<br>
 * <pre>
 *   Program program = new Program();
 *   program.set___(___);
 *   ...etc
 *   Context.getProgramWorkflowService().saveProgram(program);
 * </pre>
 */
public interface ProgramWorkflowService extends OpenmrsService {

	/**
	 * Setter for the ProgramWorkflow DataAccessObject (DAO). The DAO is used for saving and retrieving
	 * from the database
	 *
	 * @param dao - The DAO for this service
	 */
	public void setProgramWorkflowDAO(ProgramWorkflowDAO dao);

	// **************************
	// PROGRAM
	// **************************

	/**
	 * Save <code>program</code> to database (create if new or update if changed)
	 * <p>
	 * <strong>Should</strong> create program workflows<br/>
	 * <strong>Should</strong> save program successfully<br/>
	 * <strong>Should</strong> save workflows associated with program<br/>
	 * <strong>Should</strong> save states associated with program<br/>
	 * <strong>Should</strong> update detached program
	 *
	 * @param program is the Program to be saved to the database
	 * @return The Program that was saved
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#program, '" + PrivilegeConstants.MANAGE_PROGRAMS + "')")
	public Program saveProgram(Program program) throws APIException;

	/**
	 * Returns a program given that programs primary key <code>programId</code> A null value is returned
	 * if no program exists with this programId.
	 * <p>
	 * <strong>Should</strong> return program matching the given programId<br/>
	 * <strong>Should</strong> return null when programId does not exist
	 *
	 * @param programId integer primary key of the program to find
	 * @return Program object that has program.programId = <code>programId</code> passed in.
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#programId, 'Program', '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public Program getProgram(Integer programId) throws APIException;

	/**
	 * Returns a program given the program's exact <code>name</code> A null value is returned if there
	 * is no program with this name
	 * <p>
	 * <strong>Should</strong> return program when name matches<br/>
	 * <strong>Should</strong> return null when program does not exist with given name<br/>
	 * <strong>Should</strong> fail when two programs found with same name
	 *
	 * @param name the exact name of the program to match on
	 * @return Program matching the <code>name</code> to Program.name
	 * @throws APIException
	 * @throws ProgramNameDuplicatedException when there are more than one program in the dB with the
	 *             given name.
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasAuthority('" + PrivilegeConstants.GET_PROGRAMS + "')")
	@PostAuthorize("hasPermission(returnObject, '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public Program getProgramByName(String name) throws APIException;

	/**
	 * Returns all programs, includes retired programs. This method delegates to the
	 * #getAllPrograms(boolean) method
	 *
	 * @return List&lt;Program&gt; of all existing programs, including retired programs
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasAuthority('" + PrivilegeConstants.GET_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject, '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public List<Program> getAllPrograms() throws APIException;

	/**
	 * Returns all programs
	 * <p>
	 * <strong>Should</strong> return all programs including retired when includeRetired equals
	 * true<br/>
	 * <strong>Should</strong> return all programs excluding retired when includeRetired equals false
	 *
	 * @param includeRetired whether or not to include retired programs
	 * @return List&lt;Program&gt; all existing programs, including retired based on the input parameter
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasAuthority('" + PrivilegeConstants.GET_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject, '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public List<Program> getAllPrograms(boolean includeRetired) throws APIException;

	/**
	 * Returns programs that match the given string. A null list will never be returned. An empty list
	 * will be returned if there are no programs matching this <code>nameFragment</code>
	 * <p>
	 * <strong>Should</strong> return all programs with partial name match<br/>
	 * <strong>Should</strong> return all programs when exact name match<br/>
	 * <strong>Should</strong> return empty list when name does not match<br/>
	 * <strong>Should</strong> not return a null list<br/>
	 * <strong>Should</strong> return programs when nameFragment matches beginning of program name<br/>
	 * <strong>Should</strong> return programs when nameFragment matches ending of program name<br/>
	 * <strong>Should</strong> return programs when nameFragment matches middle of program name<br/>
	 * <strong>Should</strong> return programs when nameFragment matches entire program name<br/>
	 * <strong>Should</strong> return programs ordered by name<br/>
	 * <strong>Should</strong> return empty list when nameFragment does not match any
	 *
	 * @param nameFragment is the string used to search for programs
	 * @return List&lt;Program&gt; - list of Programs whose name matches the input parameter
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasAuthority('" + PrivilegeConstants.GET_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject, '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public List<Program> getPrograms(String nameFragment) throws APIException;

	/**
	 * Completely remove a program from the database (not reversible) This method delegates to
	 * #purgeProgram(program, boolean) method
	 * <p>
	 * <strong>Should</strong> delete program successfully
	 *
	 * @param program the Program to clean out of the database.
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#program, '" + PrivilegeConstants.MANAGE_PROGRAMS + "')")
	public void purgeProgram(Program program) throws APIException;

	/**
	 * Completely remove a program from the database (not reversible)
	 * <p>
	 * <strong>Should</strong> delete program successfully<br/>
	 * <strong>Should</strong> not delete child associations when cascade equals false<br/>
	 * <strong>Should</strong> throw APIException when given cascade equals true<br/>
	 * <strong>Should</strong> purge program with patients enrolled
	 *
	 * @param cascade <code>true</code> to delete related content
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#program, '" + PrivilegeConstants.MANAGE_PROGRAMS + "')")
	public void purgeProgram(Program program, boolean cascade) throws APIException;

	/**
	 * Retires the given program
	 * <p>
	 * <strong>Should</strong> retire program successfully<br/>
	 * <strong>Should</strong> retire workflows associated with given program<br/>
	 * <strong>Should</strong> retire states associated with given program
	 *
	 * @param program Program to be retired
	 * @param reason String for retiring the program
	 * @return the Program which has been retired
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#program, '" + PrivilegeConstants.MANAGE_PROGRAMS + "')")
	public Program retireProgram(Program program, String reason) throws APIException;

	/**
	 * Unretires the given program
	 * <p>
	 * <strong>Should</strong> unretire program successfully<br/>
	 * <strong>Should</strong> unretire workflows associated with given program<br/>
	 * <strong>Should</strong> unretire states associated with given program
	 *
	 * @param program Program to be unretired
	 * @return the Program which has been unretired
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#program, '" + PrivilegeConstants.MANAGE_PROGRAMS + "')")
	public Program unretireProgram(Program program) throws APIException;

	// **************************
	// PATIENT PROGRAM
	// **************************

	/**
	 * Get a program by its uuid. There should be only one of these in the database. If multiple are
	 * found, an error is thrown.
	 * <p>
	 * <strong>Should</strong> find object given valid uuid<br/>
	 * <strong>Should</strong> return null if no object found with given uuid<br/>
	 * <strong>Should</strong> return program with given uuid<br/>
	 * <strong>Should</strong> throw error when multiple programs with same uuid are found
	 *
	 * @param uuid the universally unique identifier
	 * @return the program which matches the given uuid
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#uuid, 'Program', '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public Program getProgramByUuid(String uuid);

	/**
	 * Get a program state by its uuid. There should be only one of these in the database. If multiple
	 * are found, an error is thrown.
	 * <p>
	 * <strong>Should</strong> find object given valid uuid<br/>
	 * <strong>Should</strong> return null if no object found with given uuid<br/>
	 * <strong>Should</strong> return program state with the given uuid<br/>
	 * <strong>Should</strong> throw error when multiple program states with same uuid are found
	 *
	 * @param uuid the universally unique identifier
	 * @return the program which matches the given uuid
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#uuid, 'PatientState', '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	public PatientState getPatientStateByUuid(String uuid);

	/**
	 * Save patientProgram to database (create if new or update if changed)
	 * <p>
	 * <strong>Should</strong> update patient program<br/>
	 * <strong>Should</strong> save patient program successfully<br/>
	 * <strong>Should</strong> return patient program with assigned patient program id
	 *
	 * @param patientProgram is the PatientProgram to be saved to the database
	 * @return PatientProgram - the saved PatientProgram
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#patientProgram, '" + PrivilegeConstants.ADD_PATIENT_PROGRAMS
	        + "') or hasPermission(#patientProgram, '" + PrivilegeConstants.EDIT_PATIENT_PROGRAMS + "')")
	public PatientProgram savePatientProgram(PatientProgram patientProgram) throws APIException;

	/**
	 * Returns a PatientProgram given that PatientPrograms primary key <code>patientProgramId</code> A
	 * null value is returned if no PatientProgram exists with this patientProgramId.
	 * <p>
	 * <strong>Should</strong> return patient program with given patientProgramId<br/>
	 * <strong>Should</strong> get patient program with given identifier<br/>
	 * <strong>Should</strong> return null if program does not exist
	 *
	 * @param patientProgramId integer primary key of the PatientProgram to find
	 * @return PatientProgram object that has patientProgram.patientProgramId =
	 *         <code>patientProgramId</code> passed in.
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#patientProgramId, 'PatientProgram', '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	public PatientProgram getPatientProgram(Integer patientProgramId) throws APIException;

	/**
	 * Returns PatientPrograms that match the input parameters. If an input parameter is set to null,
	 * the parameter will not be used. Calling this method will all null parameters will return all
	 * PatientPrograms in the database A null list will never be returned. An empty list will be
	 * returned if there are no programs matching the input criteria
	 * <p>
	 * <strong>Should</strong> return patient programs for given patient<br/>
	 * <strong>Should</strong> return patient programs for given program<br/>
	 * <strong>Should</strong> return patient programs with dateEnrolled on or before
	 * minEnrollmentDate<br/>
	 * <strong>Should</strong> return patient programs with dateEnrolled on or after
	 * maxEnrollmentDate<br/>
	 * <strong>Should</strong> return patient programs with dateCompleted on or before
	 * minCompletionDate<br/>
	 * <strong>Should</strong> return patient programs with dateCompleted on or after
	 * maxCompletionDate<br/>
	 * <strong>Should</strong> return patient programs with dateCompleted<br/>
	 * <strong>Should</strong> return patient programs not yet completed<br/>
	 * <strong>Should</strong> return voided patient programs<br/>
	 * <strong>Should</strong> return all patient programs when all parameters are null<br/>
	 * <strong>Should</strong> return empty list when matches not found
	 *
	 * @param patient if supplied all PatientPrograms returned will be for this Patient
	 * @param program if supplied all PatientPrograms returned will be for this Program
	 * @param minEnrollmentDate if supplied will limit PatientPrograms to those with enrollments on or
	 *            after this Date
	 * @param maxEnrollmentDate if supplied will limit PatientPrograms to those with enrollments on or
	 *            before this Date
	 * @param minCompletionDate if supplied will limit PatientPrograms to those completed on or after
	 *            this Date OR not yet completed
	 * @param maxCompletionDate if supplied will limit PatientPrograms to those completed on or before
	 *            this Date
	 * @param includeVoided if true, will also include voided PatientPrograms
	 * @return List&lt;PatientProgram&gt; of PatientPrograms that match the passed input parameters
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#patient, '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject, '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	public List<PatientProgram> getPatientPrograms(Patient patient, Program program, Date minEnrollmentDate,
	        Date maxEnrollmentDate, Date minCompletionDate, Date maxCompletionDate, boolean includeVoided)
	        throws APIException;

	/**
	 * Completely remove a patientProgram from the database (not reversible) This method delegates to
	 * #purgePatientProgram(patientProgram, boolean) method
	 * <p>
	 * <strong>Should</strong> delete patient program from database without cascade
	 *
	 * @param patientProgram the PatientProgram to clean out of the database.
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#patientProgram, '" + PrivilegeConstants.PURGE_PATIENT_PROGRAMS + "')")
	public void purgePatientProgram(PatientProgram patientProgram) throws APIException;

	/**
	 * Completely remove a patientProgram from the database (not reversible)
	 * <p>
	 * <strong>Should</strong> delete patient program from database<br/>
	 * <strong>Should</strong> cascade delete patient program states when cascade equals true<br/>
	 * <strong>Should</strong> not cascade delete patient program states when cascade equals false
	 *
	 * @param patientProgram the PatientProgram to clean out of the database.
	 * @param cascade <code>true</code> to delete related content
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#patientProgram, '" + PrivilegeConstants.PURGE_PATIENT_PROGRAMS + "')")
	public void purgePatientProgram(PatientProgram patientProgram, boolean cascade) throws APIException;

	/**
	 * Voids the given patientProgram
	 * <p>
	 * <strong>Should</strong> void patient program when reason is valid<br/>
	 * <strong>Should</strong> fail when reason is empty
	 *
	 * @param patientProgram patientProgram to be voided
	 * @param reason is the reason why the patientProgram is being voided
	 * @return the voided PatientProgram
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#patientProgram, '" + PrivilegeConstants.DELETE_PATIENT_PROGRAMS + "')")
	public PatientProgram voidPatientProgram(PatientProgram patientProgram, String reason) throws APIException;

	/**
	 * Unvoids the given patientProgram
	 * <p>
	 * <strong>Should</strong> void patient program when reason is valid
	 *
	 * @param patientProgram patientProgram to be un-voided
	 * @return the voided PatientProgram
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#patientProgram, '" + PrivilegeConstants.DELETE_PATIENT_PROGRAMS + "')")
	public PatientProgram unvoidPatientProgram(PatientProgram patientProgram) throws APIException;

	/**
	 * Get all possible outcome concepts for a program. Will return all concept answers
	 * {@link org.openmrs.Concept#getAnswers()} if they exist, then all concept set members
	 * {@link org.openmrs.Concept#getSetMembers()} if they exist, then empty List.
	 *
	 * @param programId
	 * @return outcome concepts or empty List if none exist
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#programId, 'Program', '" + PrivilegeConstants.GET_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject, '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public List<Concept> getPossibleOutcomes(Integer programId);

	// **************************
	// CONCEPT STATE CONVERSION
	// **************************

	/**
	 * Get {@code ProgramWorkflow} by internal identifier.
	 *
	 * @param workflowId the primary key of the workflow to find, null not ok
	 * @return the program workflow matching given id or null if not found
	 * @since 2.2.0
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#workflowId, 'ProgramWorkflow', '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public ProgramWorkflow getWorkflow(Integer workflowId);

	/**
	 * Get ProgramWorkflow by its UUID
	 * <p>
	 * <strong>Should</strong> find object given valid uuid<br/>
	 * <strong>Should</strong> return null if no object found with given uuid
	 *
	 * @param uuid
	 * @return program work flow or null
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#uuid, 'ProgramWorkflow', '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public ProgramWorkflow getWorkflowByUuid(String uuid);

	/**
	 * Save ConceptStateConversion to database (create if new or update if changed)
	 * <p>
	 * <strong>Should</strong> save state conversion
	 *
	 * @param conceptStateConversion - The ConceptStateConversion to save
	 * @return ConceptStateConversion - The saved ConceptStateConversion
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#conceptStateConversion, '" + PrivilegeConstants.ADD_PATIENT_PROGRAMS
	        + "') or hasPermission(#conceptStateConversion, '" + PrivilegeConstants.EDIT_PATIENT_PROGRAMS + "')")
	public ConceptStateConversion saveConceptStateConversion(ConceptStateConversion conceptStateConversion)
	        throws APIException;

	/**
	 * Returns a conceptStateConversion given that conceptStateConversions primary key
	 * <code>conceptStateConversionId</code> A null value is returned if no conceptStateConversion
	 * exists with this conceptStateConversionId.
	 * <p>
	 * <strong>Should</strong> return concept state conversion for given identifier
	 *
	 * @param conceptStateConversionId integer primary key of the conceptStateConversion to find
	 * @return ConceptStateConversion object that has conceptStateConversion.conceptStateConversionId =
	 *         <code>conceptStateConversionId</code> passed in.
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#conceptStateConversionId, 'ConceptStateConversion', '" + PrivilegeConstants.GET_PROGRAMS
	        + "')")
	public ConceptStateConversion getConceptStateConversion(Integer conceptStateConversionId) throws APIException;

	/**
	 * Returns all conceptStateConversions
	 * <p>
	 * <strong>Should</strong> return all concept state conversions
	 *
	 * @return List&lt;ConceptStateConversion&gt; of all ConceptStateConversions that exist
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasAuthority('" + PrivilegeConstants.GET_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject, '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public List<ConceptStateConversion> getAllConceptStateConversions() throws APIException;

	/**
	 * Completely remove a conceptStateConversion from the database (not reversible) This method
	 * delegates to #purgeConceptStateConversion(conceptStateConversion, boolean) method
	 *
	 * @param conceptStateConversion the ConceptStateConversion to clean out of the database.
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#conceptStateConversion, '" + PrivilegeConstants.MANAGE_PROGRAMS + "')")
	public void purgeConceptStateConversion(ConceptStateConversion conceptStateConversion) throws APIException;

	/**
	 * Completely remove a conceptStateConversion from the database (not reversible)
	 * <p>
	 * <strong>Should</strong> cascade delete given concept state conversion when given cascade is
	 * true<br/>
	 * <strong>Should</strong> not cascade delete given concept state conversion when given cascade is
	 * false
	 *
	 * @param conceptStateConversion the ConceptStateConversion to clean out of the database.
	 * @param cascade <code>true</code> to delete related content
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#conceptStateConversion, '" + PrivilegeConstants.MANAGE_PROGRAMS + "')")
	public void purgeConceptStateConversion(ConceptStateConversion conceptStateConversion, boolean cascade)
	        throws APIException;

	/**
	 * Retrieves the ConceptStateConversion that matches the passed <code>ProgramWorkflow</code> and
	 * <code>Concept</code>
	 * <p>
	 * <strong>Should</strong> return concept state conversion for given workflow and trigger
	 *
	 * @param workflow - the ProgramWorkflow to check
	 * @param trigger - the Concept to check
	 * @return ConceptStateConversion that matches the passed <code>ProgramWorkflow</code> and
	 *         <code>Concept</code>
	 * @throws APIException
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasAuthority('" + PrivilegeConstants.GET_PROGRAMS + "')")
	@PostAuthorize("hasPermission(returnObject, '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public ConceptStateConversion getConceptStateConversion(ProgramWorkflow workflow, Concept trigger) throws APIException;

	/**
	 * Get {@code ProgramWorkflowState} by internal identifier.
	 *
	 * @param stateId the primary key of the state to find, null not ok
	 * @return the program workflow state matching given id or null if not found
	 * @since 2.2.0
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#stateId, 'ProgramWorkflowState', '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public ProgramWorkflowState getState(Integer stateId);

	/**
	 * Get a state by its uuid. There should be only one of these in the database. If multiple are
	 * found, an error is thrown.
	 * <p>
	 * <strong>Should</strong> find object given valid uuid<br/>
	 * <strong>Should</strong> return null if no object found with given uuid<br/>
	 * <strong>Should</strong> return a state with the given uuid<br/>
	 * <strong>Should</strong> throw an error when multiple states with same uuid are found
	 *
	 * @param uuid the universally unique identifier
	 * @return the program workflow state which matches the given uuid
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#uuid, 'ProgramWorkflowState', '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public ProgramWorkflowState getStateByUuid(String uuid);

	/**
	 * Get a patient program by its uuid. There should be only one of these in the database. If multiple
	 * are found, an error is thrown.
	 * <p>
	 * <strong>Should</strong> find object given valid uuid<br/>
	 * <strong>Should</strong> return null if no object found with given uuid<br/>
	 * <strong>Should</strong> return a patient program with the given uuid<br/>
	 * <strong>Should</strong> throw an error when multiple patient programs with same uuid are found
	 *
	 * @param uuid the universally unique identifier
	 * @return the patient program which matches the given uuid
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#uuid, 'PatientProgram', '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	public PatientProgram getPatientProgramByUuid(String uuid);

	/**
	 * <p>
	 * <strong>Should</strong> return patient programs with patients in given cohort and programs<br/>
	 * <strong>Should</strong> return patient programs with patients in given cohort<br/>
	 * <strong>Should</strong> return patient programs with programs in given programs<br/>
	 * <strong>Should</strong> return empty list when there is no match for given cohort and
	 * programs<br/>
	 * <strong>Should</strong> not return null when there is no match for given cohort and program<br/>
	 * <strong>Should</strong> not throw NullPointerException when given cohort and programs are
	 * null<br/>
	 * <strong>Should</strong> not fail when given cohort is empty<br/>
	 * <strong>Should</strong> not fail when given program is empty
	 *
	 * @param cohort
	 * @param programs
	 * @return List&lt;PatientProgram&gt; for all Patients in the given Cohort that are in the given
	 *         programs
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#cohort, '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject, '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	public List<PatientProgram> getPatientPrograms(Cohort cohort, Collection<Program> programs);

	/**
	 * Returns a list of Programs that are using a particular concept.
	 *
	 * @param concept - The Concept being used.
	 * @return - A List of Programs
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#concept, '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject, '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	public List<Program> getProgramsByConcept(Concept concept);

	/**
	 * Returns a list of ProgramWorkflows that are using a particular concept.
	 *
	 * @param concept - The Concept being used.
	 * @return - A List of ProgramWorkflows
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#concept, '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject, '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	public List<ProgramWorkflow> getProgramWorkflowsByConcept(Concept concept);

	/**
	 * Returns a list of ProgramWorkflowStates that are using a particular concept.
	 *
	 * @param concept - The Concept being used.
	 * @return - A List of ProgramWorkflowStates
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#concept, '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject, '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	public List<ProgramWorkflowState> getProgramWorkflowStatesByConcept(Concept concept);

	/**
	 * Get a concept state conversion by its uuid. There should be only one of these in the database. If
	 * multiple are found, an error is thrown.
	 * <p>
	 * <strong>Should</strong> find object given valid uuid<br/>
	 * <strong>Should</strong> return null if no object found with given uuid<br/>
	 * <strong>Should</strong> return a program state with the given uuid<br/>
	 * <strong>Should</strong> throw an error when multiple program states with same uuid are found
	 *
	 * @param uuid the universally unique identifier
	 * @return the concept state conversion which matches the given uuid
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 */
	@PreAuthorize("hasPermission(#uuid, 'ConceptStateConversion', '" + PrivilegeConstants.GET_PROGRAMS + "')")
	public ConceptStateConversion getConceptStateConversionByUuid(String uuid);

	@Transactional(readOnly = true)
	@PreAuthorize("hasAuthority('Get Patient Program Attribute Types')")
	@PostFilter("hasPermission(filterObject, 'Get Patient Program Attribute Types')")
	public List<ProgramAttributeType> getAllProgramAttributeTypes();

	@Transactional(readOnly = true)
	@PreAuthorize("hasPermission(#programAttributeTypeId, 'ProgramAttributeType', 'Get Patient Program Attribute Types')")
	public ProgramAttributeType getProgramAttributeType(Integer programAttributeTypeId);

	@Transactional(readOnly = true)
	@PreAuthorize("hasPermission(#uuid, 'ProgramAttributeType', 'Get Patient Program Attribute Types')")
	public ProgramAttributeType getProgramAttributeTypeByUuid(String uuid);

	@PreAuthorize("hasPermission(#type, 'Manage Patient Program Attribute Types')")
	public ProgramAttributeType saveProgramAttributeType(ProgramAttributeType type);

	@PreAuthorize("hasPermission(#type, 'Purge Patient Program Attribute Types')")
	public void purgeProgramAttributeType(ProgramAttributeType type);

	@Transactional(readOnly = true)
	@PreAuthorize("hasPermission(#uuid, 'PatientProgramAttribute', '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	public PatientProgramAttribute getPatientProgramAttributeByUuid(String uuid);

	@Transactional(readOnly = true)
	@PreAuthorize("hasPermission(#patients, 'Patient', '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	// Do not filter by returnObject as it's already filtered by patient ids
	public Map<Object, Object> getPatientProgramAttributeByAttributeName(List<Integer> patients, String attributeName);

	@Transactional(readOnly = true)
	@PreAuthorize("hasAuthority('" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	@PostFilter("hasPermission(filterObject,  '" + PrivilegeConstants.GET_PATIENT_PROGRAMS + "')")
	public List<PatientProgram> getPatientProgramByAttributeNameAndValue(String attributeName, String attributeValue);
}
