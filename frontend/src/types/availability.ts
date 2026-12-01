export interface WeeklyAvailabilitySlot {
  dayOfWeek: number; // 1 = Lunes, ..., 7 = Domingo
  startTime: string; // Formato HH:mm
  endTime: string;   // Formato HH:mm
}

export interface WeeklyAvailabilityResponse {
  employeeId: string;
  slots: WeeklyAvailabilitySlot[];
}

export interface UpdateWeeklyAvailabilityRequest {
  slots: WeeklyAvailabilitySlot[];
}
