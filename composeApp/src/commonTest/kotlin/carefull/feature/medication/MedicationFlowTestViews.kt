package carefull.feature.medication

/** Opens the first (lowest-numbered) schedule of the snapshot in the editor, like a tap on its 고치기. */
fun MedicationFlowViewModel.editFirstSchedule() {
    check(startEditing(state.value.snapshot.schedules.first().id)) { "no schedule to edit" }
}
