/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
import { authorization as authorization } from "./authorization";
import { batch as batch } from "../mapping_details_shared/batch";
import { condition as condition } from "./condition";
import { decision_definition as decision_definition } from "../mapping_details_shared/decision_definition";
import { decision_requirements_definition as decision_requirements_definition } from "../mapping_details_shared/decision_requrements_definition";
import { deployment as deployment } from "../mapping_details_shared/deployment";
import { engine as engine } from "../mapping_details_shared/engine";
import { event_subscription as event_subscription } from "./event_subscription";
import { execution as execution } from "../mapping_details_shared/execution";
import { external_task as external_task } from "./external_task";
import { filter as filter } from "../mapping_details_shared/filter";
import { group as group } from "../mapping_details_shared/group";
import { historic_activity_instance as historic_activity_instance } from "../mapping_details_shared/historic_activity_instance";
import { historic_batch as historic_batch } from "../mapping_details_shared/historic_batch";
import { historic_decision_definition as historic_decision_definition } from "../mapping_details_shared/historic_decision_definition";
import { historic_decision_instance as historic_decision_instance } from "../mapping_details_shared/historic_decision_instance";
import { historic_decision_requirements_definition as historic_decision_requirements_definition } from "../mapping_details_shared/historic_decision_requirements_definition";
import { historic_detail as historic_detail } from "../mapping_details_shared/historic_detail";
import { historic_external_task_log as historic_external_task_log } from "../mapping_details_shared/historic_external_task_log";
import { historic_identity_link_log as historic_identity_link_log } from "../mapping_details_shared/historic_identity_link_log";
import { historic_incident as historic_incident } from "../mapping_details_shared/historic_incident";
import { historic_job_log as historic_job_log } from "../mapping_details_shared/historic_job_log";
import { historic_process_definition as historic_process_definition } from "../mapping_details_shared/historic_process_definition";
import { historic_process_instance as historic_process_instance } from "../mapping_details_shared/historic_process_instance";
import { historic_task_instance as historic_task_instance } from "../mapping_details_shared/historic_task_instance";
import { historic_user_operation_log as historic_user_operation_log } from "../mapping_details_shared/historic_user_operation_log";
import { historic_variable_instance as historic_variable_instance } from "../mapping_details_shared/historic_variable_instance";
import { history_cleanup as history_cleanup } from "../mapping_details_shared/history_cleanup";
import { identity as identity } from "../mapping_details_shared/identity";
import { incident as incident } from "../mapping_details_shared/incident";
import { job as job } from "./job";
import { job_definition as job_definition } from "../mapping_details_shared/job_definition";
import { message as message } from "../mapping_details_shared/message";
import { metrics as metrics } from "../mapping_details_shared/metrics";
import { migration as migration } from "../mapping_details_shared/migration";
import { modification as modification } from "../mapping_details_shared/modification";
import { process_definition as process_definition } from "./process_definition";
import { process_instance as process_instance } from "./process_instance";
import { schema_log as schema_log } from "../mapping_details_shared/schema_log";
import { signal as signal } from "../mapping_details_shared/signal";
import { task as task } from "./task";
import { task_attachment as task_attachment } from "./task_attachment";
import { task_comment as task_comment } from "./task_comment";
import { task_identity_link as task_identity_link } from "./task_identity_link";
import { task_local_variable as task_local_variable } from "./task_local_variable";
import { task_variable as task_variable } from "./task_variable";
import { telemetry as telemetry } from "../mapping_details_shared/telemetry";
import { tenant as tenant } from "../mapping_details_shared/tenant";
import { user as user } from "../mapping_details_shared/user";
import { variable_instance as variable_instance } from "./variable_instance";
import { version as version } from "./version";

export {
	authorization,
	batch,
	condition,
	decision_definition,
	decision_requirements_definition,
	deployment,
	engine,
	event_subscription,
	execution,
	external_task,
	filter,
	group,
	historic_activity_instance,
	historic_batch,
	historic_decision_definition,
	historic_decision_instance,
	historic_decision_requirements_definition,
	historic_detail,
	historic_external_task_log,
	historic_identity_link_log,
	historic_incident,
	historic_job_log,
	historic_process_definition,
	historic_process_instance,
	historic_task_instance,
	historic_user_operation_log,
	historic_variable_instance,
	history_cleanup,
	identity,
	incident,
	job,
	job_definition,
	message,
	metrics,
	migration,
	modification,
	process_definition,
	process_instance,
	schema_log,
	signal,
	task,
	task_attachment,
	task_comment,
	task_identity_link,
	task_local_variable,
	task_variable,
	telemetry,
	tenant,
	user,
	variable_instance,
	version,
};
