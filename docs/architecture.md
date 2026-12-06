# Manager architecture

## Home startup

`HomeScreen` expands the picker inside the stopped status card and consumes a pending one-time selection when it submits a manual start to `ShizukuReceiverStarter`. The explicit default action saves the choice in `ShizukuSettings`. Root detection is informational in the picker, and the starter handles capability checks and configured fallbacks. One Start/Stop button reflects the service state. The neighboring boot-start button uses `ShizukuSettings.getStartOnBoot` and `setStartOnBoot`, including the battery prompt that the Settings switch applies.

## Tab navigation

`ShizukuApp` owns the phone and watch tab layouts. The phone bar can compact while the content scrolls. Its backdrop samples a small rectangle of the pager display list for blur and edge refraction. A theme-colored translucent surface covers devices without hardware support. [Niagram's local sampling and glass effect](https://github.com/HSSkyBoy/Niagram/blob/25f58ad1dc40586fdb7c501a3ae42d4c427b60c1/TMessagesProj/src/main/java/org/telegram/ui/Components/blur3/LiquidGlassEffect.java) informed the design.
