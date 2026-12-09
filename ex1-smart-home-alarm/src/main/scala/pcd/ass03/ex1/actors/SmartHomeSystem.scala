package pcd.ass03.ex1.actors

import org.apache.pekko.actor.typed.{ActorRef, Behavior, PostStop, SupervisorStrategy}
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import pcd.ass03.ex1.model.{SensorType, Zone}

import scala.concurrent.duration.FiniteDuration

object SmartHomeSystem:

  enum Command:
    case TriggerSensor(sensorId: String, replyTo: Option[ActorRef[String]])
    case KeypadCmd(cmd: KeypadActor.Command)
    case Shutdown(replyTo: Option[ActorRef[String]])

  import Command.*

  def apply(
             pinCode: String,
             exitDelay: FiniteDuration,
             entryDelay: FiniteDuration
           ): Behavior[Command] =
    Behaviors.setup { context =>
      val siren: ActorRef[SirenActor.Command] =
        context.spawn(
          Behaviors
            .supervise(SirenActor())
            .onFailure[Throwable](SupervisorStrategy.restart),
          "siren"
        )

      val controlUnit: ActorRef[AlarmControlUnit.Command] =
        context.spawn(
          Behaviors
            .supervise(AlarmControlUnit(pinCode, exitDelay, entryDelay, siren))
            .onFailure[Throwable](SupervisorStrategy.restart),
          "alarm-control-unit"
        )

      val keypad: ActorRef[KeypadActor.Command] =
        context.spawn(
          Behaviors
            .supervise(KeypadActor("main-keypad", controlUnit))
            .onFailure[Throwable](SupervisorStrategy.restart),
          "keypad"
        )

      val sensors: Map[String, ActorRef[SensorActor.Command]] = Map(
        "front-door" -> context.spawn(
          Behaviors
            .supervise(SensorActor("front-door", SensorType.DOOR_WINDOW, Zone.PERIMETER, controlUnit))
            .onFailure[Throwable](SupervisorStrategy.restart),
          "sensor-front-door"
        ),
        "back-window" -> context.spawn(
          Behaviors
            .supervise(SensorActor("back-window", SensorType.DOOR_WINDOW, Zone.PERIMETER, controlUnit))
            .onFailure[Throwable](SupervisorStrategy.restart),
          "sensor-back-window"
        ),
        "living-motion" -> context.spawn(
          Behaviors
            .supervise(SensorActor("living-motion", SensorType.MOTION, Zone.LIVING_AREA, controlUnit))
            .onFailure[Throwable](SupervisorStrategy.restart),
          "sensor-living-motion"
        ),
        "bedroom-motion" -> context.spawn(
          Behaviors
            .supervise(SensorActor("bedroom-motion", SensorType.MOTION, Zone.SLEEPING_AREA, controlUnit))
            .onFailure[Throwable](SupervisorStrategy.restart),
          "sensor-bedroom-motion"
        )
      )

      context.log.info(
        "SmartHomeSystem initialized (exitDelay={}, entryDelay={}, sensors={})",
        exitDelay,
        entryDelay,
        sensors.keys.toSeq.sorted.mkString(", ")
      )

      Behaviors
        .receiveMessage[Command] {
          case TriggerSensor(sensorId, replyTo) =>
            sensors.get(sensorId) match
              case Some(sensorRef) =>
                sensorRef ! SensorActor.Command.Trigger()
                replyTo.foreach(_ ! s"[OK] Trigger sent to sensor '$sensorId'.")
              case None =>
                val known = sensors.keys.toSeq.sorted.mkString(", ")
                val msg = s"[ERROR] Unknown sensor '$sensorId'. Available: $known"
                context.log.warn(msg)
                replyTo.foreach(_ ! msg)
            Behaviors.same

          case KeypadCmd(cmd) =>
            keypad ! cmd
            Behaviors.same

          case Shutdown(replyTo) =>
            context.log.info("Shutdown requested for SmartHomeSystem")
            replyTo.foreach(_ ! "[OK] Shutting down SmartHomeSystem...")
            Behaviors.stopped
        }
        .receiveSignal { case (_, PostStop) =>
          context.log.info("SmartHomeSystem stopped cleanly.")
          Behaviors.same
        }
    }