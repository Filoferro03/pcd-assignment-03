package pcd.ass03.ex1.actors

import org.apache.pekko.actor.typed.ActorRef
import org.apache.pekko.actor.typed.Behavior
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import pcd.ass03.ex1.model.{SensorType, Zone}

object SensorActor:

  enum Command:
    case Trigger()

  import Command.*

  def apply(
             sensorId: String,
             sensorType: SensorType,
             zone: Zone,
             controlUnit: ActorRef[AlarmControlUnit.Command]
           ): Behavior[Command] =
    Behaviors.setup { context =>
      Behaviors.receiveMessage {
        case Trigger() =>
          context.log.info("Sensor '{}' ({}, zone {}) triggered", sensorId, sensorType, zone)
          controlUnit ! AlarmControlUnit.Command.SensorTriggered(sensorId, sensorType, zone)
          Behaviors.same
      }
    }