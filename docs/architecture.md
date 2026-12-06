# Manager architecture

## Home startup

`HomeScreen` expands the picker inside the stopped status card and consumes a pending one-time selection when it submits a manual start to `ShizukuReceiverStarter`. The explicit default action saves the choice in `ShizukuSettings`. Root detection is informational in the picker, and the starter handles capability checks and configured fallbacks. One Start/Stop button reflects the service state. The neighboring boot-start button uses `ShizukuSettings.getStartOnBoot` and `setStartOnBoot`, including the battery prompt that the Settings switch applies.
