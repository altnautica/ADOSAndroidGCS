# Changelog

All notable changes to ADOS Android GCS are recorded here. Versions follow the
app's `versionName`.

## [0.10.0] - 2026-12-29

- **Update everything together.** This version matches ADOS Drone Agent
  0.129.2. Update the phone, the ground station and the drones together.
  Through an older ground station a command could reach another drone, so
  the app does not fly through one and asks you to update it. It also says
  when a drone's software is too old to take commands over the radio.

- **Cloud sign-in is gone, Tailscale takes its place.** The cloud account,
  its queued commands and its video relay are removed. "Remote (Tailscale)"
  under Add vehicle reaches a node from anywhere at its tailnet address, and
  the node's settings can install, connect and publish Tailscale. Add nodes
  that you reached only through the cloud account again.

- **Pairing without a code.** Pairing codes are removed: pick the node on the
  network or enter its address. A node shared from another ground control
  station is added from its share link.

- **Radio transmitters as controllers.** An EdgeTX or OpenTX radio in USB
  joystick mode drives the sticks, and its switches arm, disarm, return home,
  pause and, held for three seconds, stop the motors. Channel order, reverse
  and the switch channels are set under Controls. The arm switch is refused
  until the throttle is centred.

- **A fleet behind one ground station.** The app lists every drone of a
  paired ground station, over its hotspot or its radio, and plays each one's
  video, telemetry and detection boxes through the station. Opening a drone
  asks for full quality.

- **The fleet router.** When a ground station runs its fleet over a Wi-Fi
  router, its Network page shows the router's name, the station's address on
  it and any problem. Drones on it show "Router" as their link.

- **Removing a drone.** A drone is removed from its ground station on the
  station's page. One that did not confirm keeps its slot reserved until you
  release it, so no new drone answers to the same slot.

- **The station's radio and access points.** A ground station's page shows
  whether its radio runs on the kernel driver or the userspace driver, what
  carries its mesh, and each access point's channel and number of drones.

- **Which drone gets the command.** Sticks and flight actions sent through a
  ground station name their drone. The station's own controls can be put on a
  drone from its page.

- **Rover and boat sticks.** An ArduPilot rover or boat reads a centred
  throttle stick as stopped. It was sent the range aircraft use, which drove
  it half forward.

- **Letting go of the sticks.** Turning stick control off, losing the
  controller or closing the vehicle now takes the sticks off the vehicle at
  once, instead of leaving it on the last frame until its own timeout. A
  rover or boat is stopped first.

- **What Land does.** On a plane, the Land button and its confirm sheet say
  when it will fly the mission's approach, or return and circle without
  landing.

- **Confirm the subject.** When a waiting follow finds a likely match, the
  prompt offers "This is the subject". A target is locked by its track, and
  one that moved on says "Target moved, pick again".

- **Snapshot restore.** Aircraft setup follows a parameter snapshot restore
  until the flight controller has restarted, and says how it ended.

- **Stop swarm.** While the drone is in a swarm, the cockpit's top bar has
  "Stop swarm". One press stops the swarm on every node in reach and pauses
  every drone, then lists each slot as stopped only once that drone is shown
  to have stopped, or says why it is not confirmed. "Resume swarm" hands the
  drones back.

- **Swarm aircraft on the maps.** The other aircraft of the swarm draw as
  diamonds among the tracked movers.

- **Return heights.** The node's Fleet settings list the height each swarm
  slot returns at.

- **Settings stored but not applied.** When the agent stores a setting and
  cannot apply it, the page says so with the reasons, in place of "Saved".

- **Navigation source.** With the EKF parameters unread and no Navigation
  report, a relative position reads EXT NAV, as on the other surfaces.

- **Aircraft setup reads in words.** A card says how many settings it would
  change instead of listing part of their parameter names, results name the
  choice ("Frame class: Quad"), and a plane or VTOL gets plane pictures in
  its calibration steps.

## [0.9.0] - 2026-11-30

- **Agent contract from the agent's own definitions.** The agent client reads
  version, battery, commands, tickets, PIN status, config writes and pairing
  claims through the models generated from the agent's API, in place of
  hand-written classes. CI checks the generated contract and the mirrored
  MAVLink definitions against the agent's latest release.

- **Config errors on the ground station.** When the agent cannot read its
  config file, the ground station's network and mesh tabs show the agent's
  config error in place of the values it could not read.

- **Black Box store off.** The node's logs tab no longer shows an empty
  result line when the node's Black Box store is switched off.

- **Phone radio wording.** The connect summary and the README say the phone
  receives video and transmits as the ground station with the fleet's keys.

- **Spoken prompts.** The voice setting is labelled "Spoken prompts", as in
  Mission Control.

- **Smaller source files.** The pilot link types, the demo flight controller
  setup data, and the cockpit's alert list and display settings move into
  their own files, with no behaviour change. The agent library declares the
  network-state permission its network watcher uses.

## [0.8.0] - 2026-11-25

- **Tracked movers on the maps.** The pilot's `movers` (people, vehicles and
  things its sensors see move) draw on the cockpit's local minimap and its
  map: a marker shaped and coloured by kind (a person a dot, a vehicle a
  square, an unknown mover a triangle), an arrow over two seconds of travel,
  a ring at the position's one-sigma uncertainty, all faded once a mover has
  not been measured for over a second. The `person` command limit shows as
  "Keeping distance from people" with the other limits, and the demo's
  "People nearby: keeping distance" pin shows both.

- **Whole-frame detection threshold.** The node's Video & vision settings
  list `vision.whole_frame_conf` beside `vision.confidence_threshold`, the
  least confidence a detection keeps on the agent's whole-frame pass. Both
  thresholds are now honoured by the agent's engine.

- **Fleet slot waiting for landing.** The drone Overview shows "New fleet slot
  N applies after landing." while the drone's `radioFleetApply` reads
  `deferred_armed`, and the failure while its radio restart onto it fails.
  The phone's slot reconciler takes the drone's 200 (`radio_restart:
  "pending"`) as the acknowledgement and stops re-offering a slot the drone
  refuses with 422 (`slotsRefused`) until the registry issues another.

- **Ground station re-pairing.** The ground station's Radio tab shows
  "Ground station is re-pairing: its drone is on the air with a different
  key." while the box's auto-pair re-arm (`link.pair_rearm`) runs because its
  drone is mis-keyed. The cockpit spec carries the shared `alert.gs_repairing`
  string.

- **Take-back during a take.** A take-back call from the box that arrives
  while the phone's transmitters are still opening is answered only after
  they opened and closed again; one before they start opening cancels the
  take. The phone never transmits after answering a take-back ok.
- **Uplink status after a dropped radio.** Transmitters that open and drop
  again before the handover looks (during a take, or two quick changes)
  no longer leave the state reading "transmitting": the radio's holding
  is re-checked against the state after every change of either.

- **Simulator clock badge.** While the pilot frame's `clock.source` is `sim`, the top bar shows "SIM ×N" (or "SIM ×max"), so a run at another speed never reads as real time.

- **Steady take-off phases.** The lift-off phases parsed from the pilot
  frame are the agent's new ones: `find`, `bracket`, `settle` and
  `commit` in place of `probe` and `lift`.
- **Energy-aware low-battery return.** The pilot frame's
  `battery_reserve` (the charge the return home needs, set by the
  estimate of the way home or the fixed floor) is parsed, and the
  cockpit spec carries the energy-aware return's banner string. The
  demo's low-battery scenarios carry the reserve.
- **Compute-node live map.** When the drone's capture forwarder names a
  compute node, the cockpit reads the drone's live stream on that node's
  Reconstruct extension (`/x/ws/live/<drone>`) and merges its occupancy
  tiles into the live map; a closed stream is dialled again every 2 s.
- **Speed limit on the flight-state chip.** While a skill, a goto or
  the sticks fly, the chip's secondary line says which limit cut the
  commanded speed, from the pilot's `command.limits` ("Slowed:
  obstacle", "Slowed: sensor range", "Stopped: obstacle", ...).
- **Capture extension routes.** The Visor's capture screen talks to the
  Capture extension (`com.altnautica.capture`, `/x/capture/…`), which took
  over capture from the retired single 3D-capture extension.
- **Visor-only extension pages.** An extension page or surface declared for
  the Visor profile is offered on a Visor; the profile was dropped as
  unknown, so a Visor-only page read as offered on every node.
- **The phone radio transmits as the ground.** With the fleet's keys the
  phone runs the ground's control and aux transmitters next to its
  receivers, announces itself with a presence beacon under its own ground id,
  acknowledges a drone's channel hop and follows it. The radio screen shows
  whether the uplink is sending and whether a completed hop has confirmed it.
- **Commands over the phone radio.** MAVLink (parameters, missions, commands)
  goes up the aux uplink; node-API calls go as relay requests under a fresh
  relay ticket on a fleet the phone bound itself (a box's invite carries no
  relay secret, so those are refused with the box's own reason); link
  feedback reports the phone's measurement of each drone's downlink; the
  pilot link carries sticks, release, actions and heartbeats, at a stick rate
  set in Controls (50, 20 or 10 Hz). Relay answers are RaptorQ-decoded.
- **Bind a drone over the air.** "Bind a drone" pairs a factory drone with
  no ground station: the phone opens the bind channel, sends the drone its
  key bundle through its own TCP/IP endpoint over the bind tunnel, and closes
  the connection in order before the radio stops. The bound fleet's drones
  are enrolled from their beacons and get their slot and relay secret from
  the phone; a drone that holds another ground's secret is shown as
  belonging to another ground.
- **Version 2 ground-role invites.** A box's invite now carries what the
  phone needs to stand in for it (relay secrets, system ids, transmit
  settings, regulatory domain, the box's identity and address, and the
  handover key); version 1 invites still read. Invites enrolled before this
  change carry no phone key for the handover: request keys again before
  taking the uplink.
- **Take the uplink from a ground station.** With a box's ground-role invite
  the phone receives beside the box and can take the uplink: it signs the
  request with the handover key, starts transmitting only once the box
  reports standby, and gives it back once its own transmitters read quiet.
  The box's operator can take it back; the phone answers on a local
  listener whose calls are signed by the box in their own context and must
  name that box, so a captured phone request cannot make it yield. The
  listener cuts off slow clients, serves at most four connections and runs
  on its own threads. A take or give-back finishes even if the screen is
  left, and one that fails hands the uplink back to the box. If the phone
  hears another ground transmitting while it holds the uplink, it stops at
  once. Closing the transmitters waits for any send in progress. The phone
  radio screen has Uplink and Handover sections, and a ground station's
  node page shows who holds its uplink, with a confirmed take-back.
- **Hardware video decoding, chosen and shown.** The drone's video is
  decoded by the best decoder the phone has: every decoder for the type is
  ranked, hardware before software and low-latency capable first, and
  opened in that order, falling back only when one refuses. Low-latency
  mode is requested through the platform flag and, on Qualcomm, Exynos,
  Kirin and Amlogic decoders, through their own low-latency options. The
  phone radio screen names the decoder, whether it is hardware, and low
  latency only when the decoder declares it (the platform feature, or a
  vendor option the decoder lists on Android 12+); a software fallback is
  labelled as higher latency.
- **A silent ground station relays nothing.** A drone was still reached "via
  ground station" from that station's last answer after it stopped
  answering, so a link to the drone went to the dead station first. The
  relayed reach now lasts only while the station answers.
- **Bind hardening.** Cancelling a bind still closes the connection in order
  (FIN sent and acknowledged, bounded by the close budget); the bind tunnel
  holds at most one TCP window of received bytes and reopens the window only
  as they are taken; the debug bench receivers need the adb shell's DUMP
  permission.
- **lwIP licence** in the in-app licences.
- **Alert panels explain each setting.** The "What blocks take-off" sheet and
  the Alerts list draw each alert as a card with its severity, a one-line
  summary and the parameters that differ. Each parameter row shows the
  firmware's name for it over the raw name, the current and recommended
  values with units and their meanings ("Disabled/NoAction → SmartRTL or
  Land"), and opens to the firmware's description, why ADOS wants the value
  and whether the flight controller must restart. Each action says what it
  does before it is pressed: "Review and apply 9 values" shows every change
  first, and nothing is written until Apply is held.
- **The selected drone stays connected while the app is open.** The drone
  chosen on Home keeps its link while the app is on screen (and while it is
  armed), so Fly, Setup and Parameters open on a live link instead of
  dialling one. The link notification shows whenever a drone is selected
  and the app is open. A LAN drone is held on its full-rate video profile
  while the app is open, so Fly does not wait for the encoder to restart.
- **Faster first video frame.** A video dial whose ICE has not connected
  in 3 s, or that connected without a frame in 3 s, is redialled at once
  instead of after 10 s, and an offer the phone built with no network
  candidate is replaced before it is sent. Video now appears within about a
  second of opening Fly, where it could take over 11 s before.
- **Parameters load once.** Parameter lists are kept in memory and on disk
  per flight controller. Opening Parameters or Setup shows the last known
  list at once while a background check confirms it, with a progress bar;
  the check carries on when the screen is left, and the list download stops
  waiting as soon as every value has arrived.
- **Refused keys and network changes.** A drone that refuses this phone's
  key reads "This drone no longer accepts this phone's key. Pair it again."
  on Home, with Pair offered, instead of connecting forever. Changing
  networks drops stale connections and restarts discovery at once; an
  unreachable node is polled less often, up to once a minute. Discovery
  prefers a drone's IPv4 address over a link-local IPv6 one.
- **Fewer reloads.** The cockpit layout is read at app start rather than on
  the first Fly; Plan no longer reloads the offline maps on every visit; a
  finished flight's telemetry log is decoded once per session.
- **Release build video.** The release build kept WebRTC's classes but not
  its native helper runtime, so opening Fly closed the app; the shrinker now
  keeps both.
- **Link service start.** A link that opened and closed at once could close
  the app; the link service now stops itself only after it has started.

## [0.7.0] - 2026-11-17

- **Steady take-off on the launch sheet.** A take-off goes through the
  pilot's launch. While the drone's steady take-off runs, the launch sheet
  shows its status line and detail ("Airborne. Climbing to 3 m", or the stop
  reason), and the pre-flight checklist shows the Balance check and Steady
  take-off rows from the drone. The steady take-off ships switched off on the
  agent; switched off, the row reads "Standard take-off. Steady take-off is
  off."
- **Extension take-off needs the drone armed.** An extension's take-off
  command is refused until the drone is known to be armed: the operator arms
  first.
- **Steady boxes while following.** While a target is designated, the
  agent's vision engine detects most frames only in a window around the subject.
  The detection overlay keeps the boxes from the last whole frame that lie
  outside that window until the next whole frame, or for one second, so
  other people and objects no longer blink at the whole-frame rate. A batch
  from an older agent, without the window, draws as before. The demo follow
  sends the same windowed batches.
- **Flying with no RC transmitter.** The pilot's `rc_receiver` declaration
  reads from its state. While it is `absent`, a "No controller" chip sits
  beside the "Confined" chip. The follow strip names what stops the drone and
  what a lost link does ("If the link drops for 10 s: Return home"). The
  on-screen sticks show at the widths that offer them, whatever the setting.
  The pre-flight checklist warns when the lock screen hides the link
  notification.
- **Instance id and leave.** Every pilot-stream frame carries this app
  process's instance id (`sid`), the same across reconnects. Closing the
  cockpit's pilot channel sends `bye` first. Leaving the cockpit with no
  RC declared and the drone not known to be disarmed first asks, naming
  the link-loss action and its delay. Stay cancels.
- **Heartbeat with no RC.** With no RC declared, the pilot heartbeat comes
  from a main-thread tick and goes out only while a stop control is
  reachable: the cockpit is on screen, or the link notification shows
  Pause, Land and Return where the operator can reach them (on the lock
  screen too while the phone is locked). A hung app or an unreachable
  control ends in the drone's link-loss action. With an RC transmitter the
  heartbeat is unchanged.
- **Notification controls.** While a cockpit is open, the link notification
  offers Pause, Land and Return in place of Disconnect, shown on the lock
  screen. They run the cockpit's Pause, Land and Return through the pilot,
  and reach the flight controller when the pilot does not answer.
- **Setup: no RC choice.** The "Meet ADOS Pilot" step offers ADOS Pilot
  with no RC transmitter when the vehicle offers it, with its explanation.
  It leads when no RC receiver was seen.
- **Controller feedback follows the pilot.** The controller rumbles from
  one shared rule table over the pilot state: a short pulse on a speed
  profile, owner, skill or control mode change and on a stick takeover;
  two on avoidance, a new hold reason, a speed cap or a readiness warning;
  three long ones on a lost controller, a link-loss countdown, a failsafe,
  a low-battery return, a readiness block in the air or a lost pilot
  state. Only the strongest plays per update. While the sticks own, the
  light bar shows the speed profile (Cine green-cyan, Normal blue, Sport
  orange) under the failsafe, low battery, RTH, mission and skill colours.
- **Stick readout on the flight chip.** While the sticks own, the chip
  shows the profile's effective speed limit ("Cine · 3 m/s"; the
  "Pilot · " prefix is gone, and with no limit it reads "Normal"),
  the horizontal and vertical speed and the stick input age once
  it passes 100 ms. Under any owner it shows the nearest obstacle once it
  is within two obstacle margins (amber, red inside the margin).
- **On-screen stick dead zone.** Each on-screen pad draws its dead-zone
  ring; a knob inside it sends nothing. In stick mode 1 the pads' spoken
  labels name what each stick flies. Shared golden vectors check that a
  controller and the on-screen pads condition the same way in both stick
  modes and at the dead-zone edge.
- **Controller settings.** The expo slider says it applies to the direct
  flight-controller route only; the onboard pilot flies the profile's own
  curve. The unused stick dead-zone percentage setting is gone (the
  controls screen's dead zone is the one the sticks use).
- **Radar: No returns.** A fresh lidar scan with no return in any bin and
  no other distance reads "NO RETURNS" in the warning colour, where it read
  "—". A return is a finite range above 5 cm, the pilot's own rule, so a
  scan of only near-zero bins no longer reads as an obstacle at 0.0 m.
- **Route check details.** A route check on a mission the agent has not
  downloaded yet says so ("Route not fully checked: the mission is not
  downloaded yet"); one that could not place a waypoint names it ("Route
  not fully checked: no position for waypoint 5"), and a mission longer
  than the check holds says so; a too-tight leg still reads first.
  Clearances keep the wire's precision, so 0.525 m reads 0.53 as on the
  web. The confined margin is the vehicle's outer radius (props, guards or
  cage) plus 0.1 m, whatever the open margin is set to.
- **Place class from the vehicle.** "Load from drone" and Download keep the
  class the pilot flies (or leave it unset while unknown), so Start never
  switches a confined pilot to Open. Start refuses with the pilot's own
  reason when it is absent or not answering, reads the class back until a
  newer frame reports it, and needs the pilot's route check of a confined
  mission before it arms.
- **Stall overlay.** Return and Land on the stall overlay run the Return and
  Land actions, so they reach the flight controller when the pilot does not
  answer. A SmartRTL the flight controller does not answer lands in place.
- **Low-battery landing countdown.** The GNSS-free countdown banner reads
  "Battery reserve 18% (need 20%) · Landing in 10 s".
- **Confined places.** The Launch sheet and the planner offer a place class,
  Open or Confined space, with a line explaining the margin each flies. The
  Launch sheet sends the pick to the pilot (`place_class`) before the launch;
  the planner saves it with the plan (`.plan` key `mission.placeClass`, written
  only for a confined plan) and sets it on the pilot when Start is slid,
  before arming, then reads the pilot back. A "Confined" chip shows in the
  top bar while the pilot flies the confined profile.
- **Route check.** The flight screen, the Launch sheet and the planner's
  Start sheet show the pilot's route check of the loaded mission: "Route
  clear", "Route not seen yet" or "Route too tight: leg 3→4 has 0.52 m, needs
  0.58 m" with where the tightest point is. A confined plan whose route check
  reads too tight cannot be started from the planner.
- **Speed cap by reason.** The flight-state chip's speed cap reads its
  reason's own line, such as "Near the clearance limit: 0.5 m/s max".
- **Low-battery pill item.** Once the pilot's low-battery action has fired,
  the status pill shows one critical item, "Low battery: landing" or "Low
  battery: returning home", and the pilot's own announcement folds into it.
- **Refusals.** A too-tight route, a missing propeller radius and a skip with
  no stall read as sentences.
- **Demo.** The demo pilot takes a place class on the ground and has pins for
  each route-check state, the confined speed cap and a too-tight-route hold.
- **Mission stall overlay.** When the pilot reports no progress to a
  waypoint, the cockpit shows a persistent overlay such as "No progress to
  waypoint 3 for 15 s · Skipping in 33 s" with Skip waypoint, Return and Land
  here; with no countdown it reads "Holding for you". A blocked return reads
  "Return blocked · Landing in 40 s" with Land here alone. The buttons send
  the pilot's `mission_skip`, `rth` and `land` actions. Voice prompts say
  "Mission stalled. Holding.", "Return blocked. Holding." and "Waypoint
  skipped".
- **Skipped waypoints on the planner map.** A waypoint the pilot skipped shows
  crossed out in the error colour where the vehicle's plan puts it.
- **No straight RTL in ADOS control.** When the pilot does not take a Return
  press (its state is stale, it does not answer, or the press is repeated),
  the flight controller is put in SmartRTL, or lands where SmartRTL is missing
  or refused. It no longer gets a straight RTL.
- **Return wording.** The low-battery countdown and the launch's when-done
  choice name the return along the flown path.
- **"No clear view" hold.** When a flight skill aims for a vantage point and
  no reachable point sees the subject's predicted area, the pilot holds with
  the reason `no-vantage`. The flight-state chip now reads "No clear view" for
  it instead of the raw "no vantage". A hold on stale scans still reads
  "Holding: no fresh obstacle data".
- **Position unverified.** When the drone cannot vouch for its horizontal
  position, the flight-state chip reads "Position unverified · <reason>" in
  the blocked colour (after the flight controller's RTH, Landing and
  Transition chips, with Take control while the flight controller flies its
  own mode), and the nav-source chip turns crit with FLOW DISAGREES, CORRIDOR
  or UNVERIFIED, read from a fresh pilot frame only. The reason reads in words
  from the shared spec, a lost heading or IMU feed included. Fly here is not
  offered then, through the pilot or as a reposition in GUIDED.
- **Lidar map heading.** The shared sensor-health spec carries the drone's
  new readiness item "Lidar map heading not confirmed". The preflight sheet
  and status pill show it as the drone sends it.
- **Follow-me recovery.** When the lock on the subject is lost, follow-me now
  predicts, moves to a vantage point and searches before it gives up. The
  what's-locked chip, the range panel and the target marks read "Predicting",
  "Moving to look" and "Searching" with the seconds left of the search budget;
  the range panel adds the vantage state and what hides the subject, and the
  re-acquired toast names it. The local minimap and the AR layer draw the
  search area, the subject's predicted path and the vantage point. When the
  search ends, follow-me holds and the flight screen shows "Target lost:
  holding, waiting for instructions" with the reason and its actions: search
  again, pick a target, return home, land and stop following. Holding for the
  operator keeps the target designated; a stopped follow drops it.
- **Waiting prompt input.** Return home and Land on the prompt run the same
  built-in as the left column: they open its hold-to-confirm, keep its gates
  and fall back to the flight controller when the pilot channel is down. The
  prompt never takes focus when it appears. The keys R, P, H, L and X act only
  while focus is in the prompt (Tab or the arrow keys move it there); P then
  picks a target instead of toggling picture-in-picture, and H and L open the
  confirm. With a game controller, Cross (the select button) moves focus into
  the prompt while it is shown instead of opening the skill picker; the D-pad
  then moves between its actions, Cross presses the focused one and Circle
  leaves the prompt. Running an action also leaves it, so after Pick a target
  the controller's designate, camera and zoom buttons act again. The sticks
  keep flying and the brake, return and kill buttons keep working throughout.
- **Follow settings on the rail.** The predictive search switch shows only in
  smart re-acquire mode. A when-unsure or predictive search change that
  follow-me does not apply names that setting in its toast.
- **Camera lost while waiting.** When the follow camera stops sending frames
  while follow-me waits for the operator, the prompt stays up, says the camera
  stopped and offers no search again. A follow hold names its reason from the
  shared labels, for example "Holding · Camera lost".
- **Older follow-me.** Follow-me 0.4.9 and older report `coasting` and `lost`.
  The flight screen reads them as Predicting and Holding with no waiting
  prompt, never as a follow.
- **Follow rail settings.** The rail adds When unsure (Follow | Hold) and the
  Predictive search switch beside Strict | Smart. Each writes follow-me's
  setting and stays outlined until follow-me reports it back. On a short
  phone screen they sit behind More.
- **Waiting mark.** The "Waiting for you" mark at the subject's last box is
  drawn only when that box is less than 0.9 s old.
- **Demo follow.** In demo mode Stop following stops the scripted follow
  until the follow skill flies again. The script also waits with the camera
  lost, and it echoes the rail's settings.

## [0.6.4] - 2026-11-16

- **On-screen sticks: up is up.** Pushing an on-screen pad up now flies
  forward or climbs. The pads flipped Y twice, so up flew backward and
  descended. The on-screen pads and a controller now send the same axes in
  both stick modes.

## [0.6.3] - 2026-11-14

- **Stale or missing obstacle data.** When avoidance is on and the drone's
  lidar stops reporting, the pilot holds position and refuses motion until
  fresh scans arrive, and reports the `stale` avoid state with the hold reason
  `obstacle-data-stale`: the flight-state chip reads "Holding: no fresh
  obstacle data · Obstacle data stale" in the warning colour and the AR path
  draws amber. A drone with no lidar reports `unavailable`, read as "No
  obstacle sensor" in the warning colour; its sticks fly and Fly Here is
  refused.
- **Optical flow yaw in centidegrees.** The parameter editor and import
  review hold `FLOW_ORIENT_YAW` to -17999..18000 in steps of 10 (centidegrees)
  with or without the firmware's documentation. A value off the 10 step is
  refused, such as an old 1..7 setting from the 45° scale some ground stations
  used, which ArduPilot reads as 0.01..0.07°.
- **Speed cap to one decimal.** The flight-state chip shows the GNSS-denied
  speed cap rounded to one decimal, such as "GNSS-denied: 2.5 m/s max".
- **Resume and Take control during a flight-controller failsafe.** While the
  flight controller flies its own failsafe return or landing, Resume and Take
  control are disabled with the failsafe text, as Pause already was, in the
  skill gate, on the flight-state chip button and in the Mode sheet. A flight
  controller mode the pilot has not heard yet reads as unknown. The demo pilot
  refuses Take control, Resume and Launch in the same state.
- **Copter return and brake modes on the chip.** Copter AUTO_RTL reads as the
  flight controller's return. Copter BRAKE, which holds position, reads as the
  flight controller's mode with a Take control button instead of as a landing.

## [0.6.2] - 2026-11-14

- **Full-rate video while flying.** A drone boots its camera at 320x180 and
  1 fps until a viewer asks for more. The flight screen now holds a LAN drone
  on its full-rate profile for as long as it is shown, and lets go 5 s after it
  closes. The hold is a 30 s lease renewed every 10 s on a fixed schedule; a
  failed or timed-out renewal is retried within 2 s. A promotion the drone
  refuses while its video service starts, or that times out, is retried with
  backoff for as long as the flight screen shows the drone, and keeps retrying
  when the pilot leaves the flight screen and returns within those 5 s.
- **Smoother video on emulators.** Emulators decode WebRTC video into memory
  instead of a shared texture, which lost most frames while the emulator's
  slow buffer swap held the previous one. On a phone, a session that measures
  frames going missing between the decoder and the screen for 5 s switches to
  the same output and reconnects once.
- **Lighter panel blur.** The blurred video behind the flight-screen panels is
  sampled once a second instead of four times, and an emulator no longer reads
  the video surface back for it.
- **Video diagnostics.** Each WebRTC session logs, once a second under the
  `VideoStats` tag, the frames per second received, decoded, dropped,
  delivered to the app and shown, the mean frame interval and the decoder in
  use. A debuggable build shows the same line over the main video after
  `adb shell setprop debug.ados.video.overlay 1`, and
  `debug.ados.video.bytebuffer` (`1` or `0`) forces the decoder output.
- **Steadier flight screen while video plays.** The data layers over the
  video (AR route, obstacles, depth, targets) redrew the whole flight screen on
  every display frame while their frames streamed, and the HUD, the local
  minimap, the status-pill flash and the 2 Hz readouts each redrew it again at
  their own moments. On an emulator those window redraws took the video's
  place. Everything on the flight screen that changes on its own now changes on
  one shared 10 Hz beat, so the window redraws at most 10 times a second
  whatever streams in, and the layers redraw only their own canvas. The top
  bar no longer redraws with every battery or link sample: the link age moves
  on the 2 Hz tick, and a heartbeat updates it at once only when it changes the
  arm state or mode. The AR overlay keeps placing items for the moment it
  draws, so it moves in 10 Hz steps without falling behind the video. The beat,
  the status-pill flash and the local minimap stop while the flight screen is
  hidden; the 2 Hz readouts, alerts and voice keep running.
- **Flight screen redraws only on its beat in live flight.** With a live
  drone, the window still redrew about 21 times a second: the bottom row's
  height above ground took every pilot frame (10 a second, arriving twice),
  and the battery, link quality, battery reserve and panel blur each redrew
  the screen at their own moments. All of them now change on the beat or the
  2 Hz tick, as do the flight-state chip's distances and ETA, the follow
  readouts, the countdowns (in the whole seconds they show) and the gate and
  controller hold rings, which fill while drawing instead of recomposing. A
  pad button press no longer recomposes the whole flight screen, and switching
  between touch and a controller no longer recomposes the whole app.
- **Faster STOP and Land.** The confirm sheet now draws in the frame after the
  tap; through the window's overlay layer it showed one frame later. An open
  STOP sheet no longer recomposes 60 times a second while it waits for the hold.
- **STOP, Land and Return home over any open menu.** Their confirm sheet now
  takes the top layer of the flight screen whatever is open: an open Menu, link
  popover, layer menu or target menu closes as the sheet appears, so the first
  hold on the sheet confirms. The controller tour card stays under the sheet,
  the sheet's scrim starts right under the top bar on screens with a top safe
  area, and after a controller-driven confirm closes, focus returns to the
  control that held it.
- **Sticks off the main thread.** The stick and pad loops, the controller light
  bar, and the parsing of pilot, navigation and detection frames run off the
  main thread, so a busy frame no longer delays a stick update. A batched pad
  event publishes one stick sample instead of one per historical sample.
- **Less work per frame.** The status pill, pre-flight checklist (its storage
  check now runs every 10 s), tips, skill states and alerts no longer
  re-evaluate on every pilot frame or telemetry sample, and the HUD, targets,
  layers and local minimap reuse their paths and strokes instead of allocating
  them on every draw. Panels carry no blur layer until there is a video frame
  to blur.
- **Frame diagnostics.** A debuggable build logs, every 10 s under the
  `FlightFrames` tag, the flight screen's frames per second, janky share, p50
  and p90, the mean of each frame stage and each confirm sheet's tap-to-frame
  time; `adb shell setprop debug.ados.cockpit.probe 1` adds the busiest
  composables.
- **Planned path on the local minimap.** While a go-to or a skill flies and
  the pilot's frame is fresh, the local minimap draws the pilot's planned path
  as a dashed line and a ring on its goal, in the go-to colour, or in the
  blocked colour while the pilot reports the way blocked, as the drone's own
  cockpit and Mission Control do. With a drone agent that sends the plan of a
  blocked go-to, the go-to keeps its straight way and goal on the map in the
  blocked colour; an agent that clears the plan while blocked shows none. The
  path is read with the rest of the map on every second beat, so pilot frames
  at any rate redraw the map at most 5 times a second and never recompose the
  card.
- **Blocked goal in the AR view.** The AR goal ring turns the blocked colour
  while the way to it is blocked, as the path does.
- **Speed cap on the flight-state chip.** While the drone flies without GNSS
  and its pilot caps horizontal speed, the flight-state chip shows the cap in
  m/s, as the drone's own cockpit and Mission Control do.
- **Skill states follow the pilot.** The Mode sheet, the skill picker and
  Disarm now update when only the pilot's control mode, flight controller
  failsafe, arm state, landed state or offered operations change; they waited
  for another pilot field to change.
- **Full-rate video when the drone's address changes.** A drone reached at a
  new address while the flight screen shows keeps its full-rate hold there.
  Releasing the old address no longer ended the new hold's lease, which dropped
  the drone to its thumbnail profile until the next renewal.
- **Debug video switches read once.** A debuggable build reads its
  `debug.ados.video.*` properties once per app start, only for the main video,
  and no longer leaves a `getprop` process behind for each video surface; a
  changed property takes effect on the next start.

## [0.6.1] - 2026-11-13

- When the flight controller refuses Take control, the flight screen shows its
  own reason ("The flight controller refused: …"), or "No answer from the
  flight controller" when it does not reply, instead of a raw code.

## [0.6.0] - 2026-11-13

This release covers everything since 0.5.0: eleven commits over 2026-11-12 and
2026-11-13, from a whole-app audit of the Android app, Mission Control and the
drone's own cockpit. Three threads run through it.

The first is a sharper, quieter flight screen. Panels use smaller radii and
hairline borders, every top-bar control has one height, the flight-state chip
and status pill are outlines with a status dot, and their words come from the
shared spec in sentence case. Navigation is unchanged: the flight screen is
still its own full-screen route.

The second is safety. An unknown arm state is treated as possibly airborne,
and a stale pilot frame or heartbeat no longer decides it. Manual stick input
follows the controller's stick mode, calibration and dead zone. A cancelled
controller press never clicks, so a pad disconnect cannot complete a slide to
start a mission. Missions cannot be uploaded or started over a running one,
and calibrations that could leave the motors armed are no longer offered.

The third is the rest of the app: Fly Here on the local map without GNSS, a
link popover, video Retry, the missing Menu rows, stale readings marked on
every node page, radio calibration that checks the sticks the vehicle uses,
and screens that read as words instead of ids.

### Added

- **Fly Here on the local map.** A long-press on the local minimap offers Fly
  Here without GNSS, converting the point through the flight controller's
  origin. A long-press the pilot would refuse now says why (failsafe, landed,
  control mode, not in GUIDED, pilot not answering) and opens no confirm.
- **Link popover.** Tapping the link cell opens RSSI and LQ on every width,
  and a reduced update rate is named on the cell, the popover and the Menu.
- **Video retry.** A failed stream shows a Retry button.
- **Menu rows.** Layers, Controls, Extension panels and Set up aircraft (only
  when setup is needed), in the shared spec's Menu order.
- **Pose age.** The navigation source popover shows how old the newest pose is.
- **File-size check.** `scripts/check-file-size.sh` holds Kotlin files to 500
  lines, with a baseline for the few larger ones, and runs in CI.

### Changed

- **Sentence-case flight states.** The flight-state chip reads `Link`,
  `Pilot · Normal` and `Follow · Orbit 8 m` as the shared cockpit spec words them,
  and a Fly Here long-press with no flight controller link says so.
- **Sharper, quieter flight screen.** Smaller radii, near-opaque panels with
  a light blur, hairline borders and one control height across the top bar.
  The flight-state chip and the status pill are outlines with a coloured dot,
  and their words are sentence case from the shared spec. The follow rail,
  lock chip, layer controls, vision panel, camera tabs, banners and skill chip
  draw on the same chrome.
- **Outline status chips.** Status chips, reach badges and chip actions are
  1 dp outlines with no fill; vehicle tiles are rounded squares.
- **Flight-screen words.** The remaining flight-screen strings come from the
  shared spec keys; unused resources are gone.
- **Per-vehicle layout.** The split ratio and view are remembered per vehicle.
- **Demo.** The demo flight controller's mode follows the pinned state, and
  the demo uses varied warning texts.
- **Shared spec.** Follow chips and phases read in sentence case, and a setup
  step, an unlisted owner or control mode reads as words ("Autotune roll")
  rather than capitals.
- **Link age.** The link cell follows the shared age format: one decimal
  under 10 s, then whole seconds rounded half up.

### Fixed

- **Camera zoom.** The zoom buttons and controller zoom send continuous zoom
  (a rate, then stop) instead of the step type autopilots refuse, so the
  vehicle's camera zooms instead of falling back to digital zoom.
- **Camera zoom stop.** The stop goes out 400 ms after the zoom starts, even
  when the start's acknowledgement is lost or still in progress, and a second
  stop follows a start the camera settles late, so a press no longer zooms
  for up to 11 seconds.
- **No video source.** A vehicle that reports no camera (video error, empty
  camera roster) shows "No video source" and drops the last frame instead of
  "Video failed" with Retry over a frozen picture.
- **Mission ETA.** The flight-state chip keeps the next waypoint's ETA when
  the video follows a camera without the waypoint in frame (a belly camera)
  or no camera at all: the chip holds its own route lease on the forward
  camera while a mission runs and the cockpit is on screen, and releases it
  when the app goes to the background.
- **FC warnings.** The status pill lists every held flight-controller warning
  text instead of the newest four.
- **Parameter confirmations.** A saved or clamped value reads at the precision
  the list shows (0.135), not the widened float.
- **Demo Fly Here.** A LAND picked while a demo goto still shows is no longer
  switched back to GUIDED when the goto window ends.
- **Unknown arm state.** Without a flight-controller link the pilot's arm
  state is unknown and is treated as possibly airborne: no tips, Land rather
  than Take off, pre-flight items hidden.
- **Stale pilot.** A pilot frame is used only while it is fresh, with the
  spec's stale age (a frame at exactly the stale age is stale); otherwise the
  heartbeat answers.
- **Cancelled controller press.** A chord start or a pad disconnect cancels a
  held select: no button, chip, tile or menu row clicks on that release, and a
  hold-to-confirm or a slide-to-confirm driven by the key stops without firing.
- **Banner cause.** Pilot banners name their cause.
- **Phone layout.** Snackbars sit above the bottom row and the map card no
  longer repeats its title; the centre banner no longer covers the heading.
- **Hit targets.** Card dots, the Menu, the lock chip's release and each half
  of the follow rail's Strict/Smart toggle are 48 dp targets.
- **Credential vault test** runs on a test dispatcher and no longer flakes.
- **Outside the flight screen.** Home, Connect, node, configure, planner, logs
  and settings screens no longer show raw ids, enum names or server messages,
  use one "Add a node" label, and their small rows are 48 dp targets.
- **Manual control.** Stick input follows the controller's stick mode,
  calibration and dead zone.
- **Mission guards.** Upload and start are refused while a mission is flying,
  from every entry point; the reason says to switch out of AUTO. Upload also
  waits while the arm state is unknown.
- **Missions for surface vehicles.** Rover, boat and sub missions at 0 m or
  below are no longer blocked from upload.
- **Plan drafts.** An unsaved plan is kept as a draft; a plan discarded on
  leaving, replaced through New or Load, or saved just before leaving, no
  longer comes back as a draft.
- **Survey geometry.** Survey passes follow the set bearing, are centred on
  the area and drop zero-length passes.
- **Calibration.** Compass-motor calibration is no longer offered, and ESC
  calibration only on PX4 multirotors. Airspeed calibration works on
  ArduPilot planes that have an airspeed sensor configured. PX4 compass
  calibration follows the flight controller's progress and Cancel stops it on
  the vehicle, and the reboot prompt appears only on ArduPilot.
- **Radio calibration Save** checks the sticks the vehicle actually maps, on
  PX4 and ArduPilot, rovers and boats included (channels 1-4 while PX4 has no
  stick map yet; throttle plus a steering stick on a PX4 rover or boat), and
  refuses with a reason until they have moved or while the stick map is not
  loaded.
- **Parameters.** Closing a parameter-file apply part-way names the value
  whose write was not confirmed; counter and sensor-ID parameters stay
  read-only even when their documentation does not flag them; setup steps
  recover on their own after a reconnect.
- **Logs.** Sharing a log whose file is gone removes it from the list, a
  failed onboard-log download offers Retry and a share of the part that
  arrived, and a flight record is written once even if the first write fails
  at arm. Skipped import items show their row number,
  and loading the plan the drone reports has its own button label.
- **Disclaimer and licences.** The disclaimer must be accepted before the app
  opens (pair links wait for it), and each licence row opens its bundled text.
- **Language.** The app ships in English only.
- **Home and Quick menu vitals.** A silent flight controller's last mode,
  battery and arm state no longer show as live: while the link is open they
  read unknown and never Ready; after it closes the last reading stays without
  the arm state and says how long ago the vehicle was last heard.
- **Ground station.** Joining a Wi-Fi network on an armed ground station whose
  access point is up asks before standing the access point down. Relayed nodes
  no longer flip to stale between their slower polls. The Retry buttons on the
  ground-station and Visor tabs reload at once, and the agent page's live
  readouts stop polling while the app is in the background.
- **Node pages** mark stale readings and ask before uninstall, restart,
  leaving Wi-Fi, turning the access point off and sharing.
- **Arm state on the flight screen.** The status pill, the vision layers and
  the left column read the arm state only from a fresh pilot frame or a fresh
  heartbeat, so a stale "disarmed" no longer shows pre-flight items or Take off
  while the drone may be flying.
- **Fly Here from the local map** places the target from the flight
  controller's own origin and the drone as drawn, with or without GNSS, and
  the demo drone flies to it, held by the pilot (or back in a pinned mode).
  With neither a fresh pilot nor a fresh heartbeat a long-press says the
  landed state is unknown. Fly Here through the flight controller is
  refused while the pilot reports a flight-controller failsafe.
- **Setup errors** show the shared spec's words for every setup error code;
  a code without spec words, or a stopped setup service, reads as a refusal
  rather than a link failure.

## [0.5.0] - 2026-11-10

This release covers everything since 0.4.0: seventy-one commits, all on
2026-11-10. It is a second pass over the flight screen that 0.4.0 introduced,
with three threads running through it.

The first is one behaviour on every cockpit. The flight-state chip, the status
pill, pilot refusals, the link-loss line and the tips queue are ports held to
the same golden case files as the web cockpits, and every flight-screen word,
confirm hold, take-off limit and Menu order comes from the shared cockpit
spec. A refusal reads "Not ready: Controller" instead of a raw code, and the
link-loss countdown names the configured action.

The second is safety on the flight screen. Pause never cancels a flight
controller failsafe on any route, Disarm waits for a known landing, STOP stays
enabled while disarmed and always asks for the 3 s hold, every controller
binding of the emergency stop waits for that full hold, and every sheet,
dialog and menu opens below the top bar so STOP takes the first press.

The third is first use without interruptions: contextual tips on the ground,
an aircraft setup offer instead of a wizard that opened by itself, and a
notification permission asked only on Home.

### Added

- **Contextual tips.** One-line tips beside their controls on the flight
  screen, one at a time, on the ground and disarmed only, never over STOP, the
  top bar, the left column, the flight-state chip or an alert. A tip hidden for
  a moment by a banner or sheet keeps its turn. Settings has Reset tips.
- **Camera settings sheet.** Camera and stream, picture-in-picture, digital
  zoom and recording over the flight screen. Without a camera that zooms or
  shoots, zoom goes digital (1×, 2×, 4×) and a photo saves the shown frame.
- **Aircraft setup offer.** Offered once per flight controller, on the ground,
  for the selected vehicle while its link is open, with Open and Later.
- **Demo states.** Settings can pin the demo drone to any flight-screen state,
  including a flight controller failsafe; demo layers follow the demo pilot.

### Changed

- **Shared chip and pill.** The chip follows the shared rules case for case:
  hold reasons by their wire names, TAKING OFF with Abort during a launch,
  FAILSAFE first on its second line, a paused mission with Resume, the tuning
  step from the pilot frame, a skill's detail, and the setup button only when
  setup is needed. The pill grades storage on percent used (90 % and 97 %),
  lists the flight controller failsafe and a relayed PreArm text, and orders
  items worst first. The alert list uses the shared severity glyphs.
- **Spec words.** Flight-screen texts, skill reasons, toasts and command
  results read from the cockpit spec strings, as sentences.
- **Top bar.** The link cell shows the age of the newest frame with colour
  bands, the battery shows time to reserve, the controller cell reads "No
  controller" until a pad is seen, and the layer button shows the layers icon
  and the level name.
- **Layout.** The split divider defaults to half within 30 to 70 %; a short
  right column drops the gimbal pad first, then zoom; instrument tapes keep to
  the centre zone, clear of the left column and card; the follow range panel
  no longer repeats AGL.
- **Launch.** Take-off defaults to 3 m within 1 to 120 m, from the spec. Abort
  sends a pause before arming. On-screen sticks count as a controller in the
  pre-flight check where they are shown.
- **Fly Here.** By the flight controller route only in GUIDED; with a stale
  pilot state it sends the point to the flight controller instead of waiting.
- **Emergency stop sheet.** Titled Emergency stop, with one hold button that
  counts down the time still needed. Every controller binding of the
  emergency stop runs as the full 3 s hold.
- **Aircraft setup.** The wizard no longer opens by itself on connect.
  The notification permission is asked only on Home with no vehicle armed.

### Fixed

- **Pause during a failsafe.** Refused on the pilot route and on the routes
  straight to the flight controller (ArduPilot and PX4 mode names).
- **Disarm.** Waits until the drone is known to be on the ground; the landed
  state is requested on connect and again after the flight controller is heard
  after a silence. Betaflight and iNav, which report no landed state, keep the
  confirm only.
- **View switch freeze.** Switching views no longer freezes the flight screen
  with a software-drawn video (the demo drone).
- **Pad chords.** A chord (kill, return home) never also moves or closes a
  sheet, and a hold-to-confirm cannot complete after its button is let go.
- **Stale pilot.** A stalled pilot leaves no countdown, banner or handover on
  screen, and its frozen state never hides flight controller warnings.
- **Mode sheet.** The FC modes section is back.
- **Controller Back.** Closes the overlay drawn on top.

### Notes

- Pairs with ADOS Drone Agent 0.109.101 or later for the shared cockpit spec,
  the pilot failsafe flag and the refusal codes.

## [0.4.0] - 2026-11-10

### Flight screen

- A new landscape cockpit with one top bar: battery with reserve and time to
  empty, link, navigation source and controller on the left; the layer button,
  Menu and STOP on the right. STOP is always fully visible, never scrolled away
  or moved into the Menu. A status pill in the top bar carries warnings and
  relayed status texts.
- A clean centre: reticle, heading and horizon marks, the AR route and detection
  boxes. The flight instruments (pitch ladder, speed and altitude tapes, heading
  scale) draw only at the new Instruments layer level.
- A bottom telemetry row with distance, height, horizontal and vertical speed,
  and altitude above ground with its reference named.
- A mission chip with the time to the next waypoint and a transition chip for
  VTOL aircraft.

### Home and controller

- A console-style Home stage and a Quick menu, including the mission from the
  drone.
- DualShock 4 support: pairing guide, button maps, a live input test, light bar
  colours, and a short controller tour the first time a pad connects in the
  cockpit. In the cockpit, PS is the brake and return button.
- A controls editor with the controller drawing, calibration and binding rules.
  It lists extension bindings that collide with a key already in use.

### Data layers

- Route, obstacles, depth and detection targets drawn over the video in one
  layer canvas, with a layer button and a Vision side panel.
- Every layer shows its age: it dims after 500 ms without fresh data and hides
  after 2 s with an "unavailable" notice.
- When the live navigation stream cannot open, the cockpit polls at 2 Hz and
  says "Reduced update rate (radio)".

### Safety

- Pause, return, land and kill reach the flight controller's own command path
  when the onboard pilot channel is down or stale, instead of being refused.
- Pilot actions wait for the drone's answer and show the reason for a refusal.
  Changing the flight mode stops the active motion skill first.
- Sticks reach the flight controller directly only in manual control or for a
  flight controller attached to the phone.
- Going to a map point while in the air asks for a hold to confirm. Under ADOS
  control, when the drone offers it, the onboard pilot flies the point and takes
  over from any running mission or skill; otherwise the flight controller's
  reposition flies it. Each pilot refusal reads as a sentence.
- The newest flight command always wins: an older pause, return, land or kill
  still waiting on the pilot never falls back to the flight controller after a
  newer command (including a Mode sheet change), and if the pilot accepts the
  older one late, the newer command is sent again so the drone ends on it. Only
  flight commands count (mode changes, arm, disarm, takeoff, Fly Here and the
  recovery commands); an EKF source switch or other configuration command never
  cancels a pending pause, return, land or kill.
- Fly Here refused during a failsafe return or landing reads as a sentence.
- A hidden layer's "unavailable" chip sits in the video's free corner, clear of
  the top bar and banners.
- Relayed flight controller texts keep the newest critical alert and the newest
  warnings in the status pill.

### Setup

- An aircraft setup wizard with guided calibration, routed through the drone's
  agent when one is connected.
- The planner flags a different plan on the drone, draws it dashed and offers
  Load from drone.
