package pcd.ass03.ex1.actors

import org.apache.pekko.actor.typed.{ActorRef, Behavior}
import org.apache.pekko.actor.typed.scaladsl.{ActorContext, Behaviors, TimerScheduler}
import pcd.ass03.ex1.model.{SensorType, Zone}

import scala.concurrent.duration.FiniteDuration

object AlarmControlUnit:

  enum AlarmState:
    case DISARMED, EXIT_DELAY, ARMED, ENTRY_DELAY, ALARM

  final case class TriggerInfo(
                                sensorId: String,
                                sensorType: SensorType,
                                zone: Zone
                              )

  enum Response:
    case CommandAccepted(message: String)
    case CommandRejected(reason: String)
    case InvalidOperation(message: String)

  enum Command:
    case Arm(pin: String, zones: Set[Zone], replyTo: ActorRef[Response])
    case Disarm(pin: String, replyTo: ActorRef[Response])
    case GetState(replyTo: ActorRef[StateInfo])
    case SensorTriggered(sensorId: String, sensorType: SensorType, zone: Zone)
    private[actors] case ExitDelayExpired()
    private[actors] case EntryDelayExpired(triggerInfo: TriggerInfo)

  final case class StateInfo(
                              state: AlarmState,
                              activeZones: Set[Zone],
                              sirenActive: Boolean
                            )

  private case object ExitTimerKey
  private case object EntryTimerKey

  import AlarmState.*
  import Command.*
  import Response.*

  def apply(
             pinCode: String,
             exitDelay: FiniteDuration,
             entryDelay: FiniteDuration,
             siren: ActorRef[SirenActor.Command]
           ): Behavior[Command] =
    Behaviors.setup { context =>
      Behaviors.withTimers { timers =>
        new Controller(context, timers, pinCode, exitDelay, entryDelay, siren).disarmed()
      }
    }

  private final class Controller(
                                  context: ActorContext[Command],
                                  timers: TimerScheduler[Command],
                                  pinCode: String,
                                  exitDelay: FiniteDuration,
                                  entryDelay: FiniteDuration,
                                  siren: ActorRef[SirenActor.Command]
                                ):

    private def isValidPin(pin: String): Boolean =
      pin != null && pin == pinCode

    def disarmed(): Behavior[Command] =
      Behaviors.receiveMessage {
        case Arm(pin, zones, replyTo) =>
          if !isValidPin(pin) then
            replyTo ! CommandRejected("Invalid PIN.")
            Behaviors.same
          else if zones.isEmpty then
            replyTo ! CommandRejected("At least one zone must be selected.")
            Behaviors.same
          else
            context.log.info("Arming requested for zones {} (exit delay: {})", zones, exitDelay)
            timers.startSingleTimer(ExitTimerKey, ExitDelayExpired(), exitDelay)
            replyTo ! CommandAccepted(s"Arming started in ${exitDelay.toSeconds}s.")
            exitDelayBehavior(zones)

        case Disarm(_, replyTo) =>
          replyTo ! InvalidOperation("System is already DISARMED.")
          Behaviors.same

        case GetState(replyTo) =>
          replyTo ! StateInfo(DISARMED, Set.empty, sirenActive = false)
          Behaviors.same

        case SensorTriggered(sensorId, _, zone) =>
          context.log.debug("Ignoring sensor '{}' (zone {}) while DISARMED", sensorId, zone)
          Behaviors.same

        case ExitDelayExpired() | EntryDelayExpired(_) =>
          Behaviors.same
      }

    private def exitDelayBehavior(targetZones: Set[Zone]): Behavior[Command] =
      Behaviors.receiveMessage {
        case Arm(_, _, replyTo) =>
          replyTo ! InvalidOperation("System is already in EXIT_DELAY.")
          Behaviors.same

        case Disarm(pin, replyTo) =>
          if !isValidPin(pin) then
            replyTo ! CommandRejected("Invalid PIN.")
            Behaviors.same
          else
            timers.cancel(ExitTimerKey)
            context.log.info("Arming cancelled during EXIT_DELAY; returning to DISARMED")
            replyTo ! CommandAccepted("Arming cancelled. System DISARMED.")
            disarmed()

        case GetState(replyTo) =>
          replyTo ! StateInfo(EXIT_DELAY, targetZones, sirenActive = false)
          Behaviors.same

        case SensorTriggered(sensorId, _, zone) =>
          context.log.debug("Ignoring sensor '{}' (zone {}) during EXIT_DELAY", sensorId, zone)
          Behaviors.same

        case ExitDelayExpired() =>
          context.log.info("Exit delay elapsed; system is now ARMED on zones {}", targetZones)
          armed(targetZones)

        case EntryDelayExpired(_) =>
          Behaviors.same
      }

    private def armed(activeZones: Set[Zone]): Behavior[Command] =
      Behaviors.receiveMessage {
        case Arm(_, _, replyTo) =>
          replyTo ! InvalidOperation("System is already ARMED. Disarm first.")
          Behaviors.same

        case Disarm(pin, replyTo) =>
          if !isValidPin(pin) then
            replyTo ! CommandRejected("Invalid PIN.")
            Behaviors.same
          else
            context.log.info("System disarmed from ARMED state")
            replyTo ! CommandAccepted("System DISARMED.")
            disarmed()

        case GetState(replyTo) =>
          replyTo ! StateInfo(ARMED, activeZones, sirenActive = false)
          Behaviors.same

        case SensorTriggered(sensorId, sensorType, zone) =>
          if activeZones.contains(zone) then
            val info = TriggerInfo(sensorId, sensorType, zone)
            context.log.warn(
              "Intrusion in active zone {} by sensor '{}' ({}); starting entry delay ({})",
              zone,
              sensorId,
              sensorType,
              entryDelay
            )
            timers.startSingleTimer(EntryTimerKey, EntryDelayExpired(info), entryDelay)
            entryDelayBehavior(activeZones, info)
          else
            context.log.info(
              "Sensor '{}' in inactive zone {} triggered while ARMED; ignored",
              sensorId,
              zone
            )
            Behaviors.same

        case ExitDelayExpired() | EntryDelayExpired(_) =>
          Behaviors.same
      }

    private def entryDelayBehavior(activeZones: Set[Zone], triggerInfo: TriggerInfo): Behavior[Command] =
      Behaviors.receiveMessage {
        case Arm(_, _, replyTo) =>
          replyTo ! InvalidOperation("Cannot arm while in ENTRY_DELAY.")
          Behaviors.same

        case Disarm(pin, replyTo) =>
          if !isValidPin(pin) then
            replyTo ! CommandRejected("Invalid PIN.")
            Behaviors.same
          else
            timers.cancel(EntryTimerKey)
            context.log.info("System disarmed in time during ENTRY_DELAY")
            replyTo ! CommandAccepted("System DISARMED in time.")
            disarmed()

        case GetState(replyTo) =>
          replyTo ! StateInfo(ENTRY_DELAY, activeZones, sirenActive = false)
          Behaviors.same

        case SensorTriggered(sensorId, _, _) =>
          context.log.debug("Ignoring additional sensor '{}' during ENTRY_DELAY", sensorId)
          Behaviors.same

        case EntryDelayExpired(info) =>
          context.log.error(
            "Entry delay expired! Triggering ALARM due to sensor '{}' in zone {}",
            info.sensorId,
            info.zone
          )
          siren ! SirenActor.Command.Activate(s"Intrusion in ${info.zone} (${info.sensorId})")
          alarm(activeZones, info)

        case ExitDelayExpired() =>
          Behaviors.same
      }

    private def alarm(activeZones: Set[Zone], triggerInfo: TriggerInfo): Behavior[Command] =
      Behaviors.receiveMessage {
        case Arm(_, _, replyTo) =>
          replyTo ! InvalidOperation("System is in ALARM state. Disarm first.")
          Behaviors.same

        case Disarm(pin, replyTo) =>
          if !isValidPin(pin) then
            replyTo ! CommandRejected("Invalid PIN. Alarm remains active.")
            Behaviors.same
          else
            context.log.info("Valid PIN entered in ALARM state; deactivating siren")
            siren ! SirenActor.Command.Deactivate()
            replyTo ! CommandAccepted("Alarm cleared. System DISARMED.")
            disarmed()

        case GetState(replyTo) =>
          replyTo ! StateInfo(ALARM, activeZones, sirenActive = true)
          Behaviors.same

        case SensorTriggered(sensorId, _, _) =>
          context.log.debug("Ignoring sensor '{}' while already in ALARM", sensorId)
          Behaviors.same

        case ExitDelayExpired() | EntryDelayExpired(_) =>
          Behaviors.same
      }