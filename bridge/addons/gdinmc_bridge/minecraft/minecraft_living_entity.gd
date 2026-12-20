class_name MinecraftLivingEntity
extends MinecraftEntity

## A living entity in the Minecraft world, such as a player, a mob or an animal.
##
## It adds health, armour, the items it holds and wears, its attributes, its effects and its target to
## [MinecraftEntity]. Only a living entity emits [signal MinecraftEntity.hurt] and [signal MinecraftEntity.died]. Check
## an entity with [code]as[/code] to read these values:
## [codeblock]
## var living := entity as MinecraftLivingEntity
## if living != null and living.health < living.max_health / 2.0:
## 	print(living.name, " is badly hurt.")
## [/codeblock]
## Your game always knows health, armour, held and worn items and the attributes Minecraft sends to every client.
## [member effects], the other attributes and [member target] come only from a server that runs GDinMC, as
## [method Minecraft.has_server_values] explains.

const _ARMOR_SLOTS := {&"head": _GameProtocol.EquipmentSlot.HEAD, &"chest": _GameProtocol.EquipmentSlot.CHEST,
		&"legs": _GameProtocol.EquipmentSlot.LEGS, &"feet": _GameProtocol.EquipmentSlot.FEET,
		&"body": _GameProtocol.EquipmentSlot.BODY}

## The entity's health in half hearts, so 20 is ten full hearts.
var health: float:
	get: return _health
## The most health the entity can have, in half hearts. A player has 20.
var max_health: float:
	get: return _max_health
## The golden hearts above [member health], such as a golden apple gives, in half hearts.
var absorption: float:
	get: return _absorption
## The entity's armour points, from 0 to 30. Each point is half an icon on the armour bar, which shows up to 20.
var armor: int:
	get: return _armor
## The item in the entity's main hand, or null when the hand is empty.
var held_item: MinecraftItem:
	get: return _equipment[0]
## The item in the entity's off hand, or null when it is empty.
var offhand_item: MinecraftItem:
	get: return _equipment[1]
## The armour the entity wears, as 4 items for its head, chest, legs and feet in that order, each null when that slot
## is empty. Gives a new array each time you read it.
var armor_items: Array[MinecraftItem]:
	get: return _equipment.slice(2)
## Whether the entity is a baby, such as a piglet or a baby zombie.
var baby: bool:
	get: return (_flags & _GameProtocol.EntityFlag.BABY) != 0
## How many arrows stick out of the entity.
var arrows_stuck: int:
	get: return _arrows
## The entity's attributes, by id to their current value, such as [code]&"minecraft:generic.movement_speed"[/code] or
## [code]&"minecraft:generic.max_health"[/code]. Without GDinMC on the server, it holds only the attributes Minecraft
## sends to every client. The Dictionary is read-only.
var attributes: Dictionary[StringName, float]:
	get: return _attributes
## The entity's effects, by id to a Dictionary with [code]&"level"[/code] and [code]&"ticks_left"[/code], such as
## [code]{&"minecraft:slowness": {&"level": 3, &"ticks_left": 580}}[/code]. Level 1 is the effect with no number, such
## as Slowness I. [code]ticks_left[/code] counts down with Minecraft's ticks, 20 a second, and is -1 for an endless
## effect. Gives a new Dictionary each time you read it.
##
## Null when the server does not run GDinMC, until the server has sent this entity's effects, and for another player
## unless the server's [code]readOtherPlayers[/code] setting is on.
var effects: Variant:
	get: return _effects_now()
## The entity this mob attacks, or null. Always null when the server does not run GDinMC, and while the target is an
## entity your Minecraft client does not know about.
var target: MinecraftEntity:
	get: return _tracked(_target) if Minecraft.has_server_values() else null

var _health := 0.0
var _max_health := 0.0
var _absorption := 0.0
var _armor := 0
var _arrows := 0
# The main hand, off hand, head, chest, legs and feet, as EQUIPMENT orders them.
var _equipment: Array[MinecraftItem] = [null, null, null, null, null, null]
var _attributes: Dictionary[StringName, float] = {}
# Whether LIVING came since the entity last entered, so a drop is measured within its stay.
var _has_health := false
# Each effect's id to its amplifier and the tick it ends at, -1 for never, as EFFECTS last sent them. A
# [code]Dictionary[StringName, Vector2i][/code], or null before the first EFFECTS of the entity's stay.
var _effects: Variant = null
# The target's network id from TARGET, -1 for none.
var _target := -1


## [P] Sets the entity's health in half hearts, up to [member max_health]. 0 kills it, so it dies and drops what it
## carries. It gives false for an entity that is already dying. Like every change to an entity, it gives true once
## Minecraft made it, so call it with [code]await[/code].
func set_health(to_health: float) -> bool:
	return await _act(_GameProtocol.ActionOp.HEALTH, _GameProtocol.float_action(_id, to_health))


## [P] Sets the golden hearts above [member health], in half hearts. It gives false past the entity's
## [code]minecraft:generic.max_absorption[/code] attribute, which is 0 unless an effect such as Absorption or
## [method set_attribute_base] raises it.
func set_absorption(to_absorption: float) -> bool:
	return await _act(_GameProtocol.ActionOp.ABSORPTION, _GameProtocol.float_action(_id, to_absorption))


## [P] Deals [param amount] of damage, in half hearts, as Minecraft's generic damage, so armour and effects lower it. It
## gives false where Minecraft ignores the damage, such as on a player in creative mode.
func damage(amount: float) -> bool:
	return await _act(_GameProtocol.ActionOp.DAMAGE, _GameProtocol.float_action(_id, amount))


## [P] Sets the base value of the attribute [param id], such as [code]&"minecraft:generic.max_health"[/code].
## [member attributes] reads the value with its modifiers.
func set_attribute_base(id: StringName, value: float) -> bool:
	return await _act(_GameProtocol.ActionOp.ATTRIBUTE_BASE, _GameProtocol.attribute_action(_id, value, id))


## [P] Gives the entity the effect [param id], such as [code]&"minecraft:night_vision"[/code], for [param ticks]
## ticks, 20 a second, or -1 for endless, at [param level], 1 for the effect with no number. It gives false, as
## [code]/effect[/code] fails, where the entity cannot take the effect or already has it stronger.
func add_effect(id: StringName, ticks: int, level := 1) -> bool:
	return await _act(_GameProtocol.ActionOp.ADD_EFFECT, _GameProtocol.effect_action(_id, ticks, level, id))


## [P] Takes the effect [param id] away. It gives true also when the entity did not have it.
func remove_effect(id: StringName) -> bool:
	return await _act(_GameProtocol.ActionOp.REMOVE_EFFECT, _GameProtocol.text_action(_id, id))


## [P] Makes a mob attack [param new_target], or stop with null. The mob's own mind may pick another target later. It
## gives false for an entity that is not a mob, and at once when [param new_target] is not present.
func set_target(new_target: MinecraftEntity) -> bool:
	if new_target != null and not new_target._present:
		return false
	var other := new_target._id if new_target != null else -1
	return await _act(_GameProtocol.ActionOp.TARGET, _GameProtocol.int_action(_id, other))


## [P] Puts [param count] of [param item] in the entity's main hand. [param item] is Minecraft's item text, as
## [code]/give[/code] takes it, such as [code]"minecraft:diamond_sword[minecraft:damage=5]"[/code]. A count of 0
## empties the hand, and a count past the item's stack gives false.
func set_held_item(item: String, count := 1) -> bool:
	return await _set_equipment(_GameProtocol.EquipmentSlot.MAINHAND, item, count)


## [P] Puts [param count] of [param item] in the entity's off hand, as [method set_held_item] does.
func set_offhand_item(item: String, count := 1) -> bool:
	return await _set_equipment(_GameProtocol.EquipmentSlot.OFFHAND, item, count)


## [P] Puts [param count] of [param item] in the armour [param slot]: [code]&"head"[/code], [code]&"chest"[/code],
## [code]&"legs"[/code], [code]&"feet"[/code], or [code]&"body"[/code] for a horse's or a wolf's armour.
func set_armor_item(slot: StringName, item: String, count := 1) -> bool:
	return await _set_equipment(_ARMOR_SLOTS.get(slot, 255), item, count)


## [P] Makes the entity a baby, or grown up. It gives false for an entity that has no baby.
func set_baby(on: bool) -> bool:
	return await _act(_GameProtocol.ActionOp.BABY, _GameProtocol.byte_action(_id, 1 if on else 0))


## [P] Sets how many arrows stick out of the entity.
func set_arrows_stuck(count: int) -> bool:
	return await _act(_GameProtocol.ActionOp.ARROWS, _GameProtocol.int_action(_id, count))


func _set_equipment(slot: int, item: String, count: int) -> bool:
	return await _act(_GameProtocol.ActionOp.EQUIPMENT, _GameProtocol.slot_item_action(_id, slot, count, item))


func _enter(id: int, entity_uuid: String, entity_type: StringName) -> void:
	super(id, entity_uuid, entity_type)
	_has_health = false
	# The server sends them anew for each stay, and only once it knows them.
	_effects = null
	_target = -1


# Takes LIVING's values, and gives how far health and absorption dropped since the last, or 0.
func _set_living(entity_health: float, entity_max_health: float, entity_absorption: float, entity_armor: int,
		arrows: int) -> float:
	var drop := _health + _absorption - entity_health - entity_absorption if _has_health else 0.0
	_has_health = true
	_health = entity_health
	_max_health = entity_max_health
	_absorption = entity_absorption
	_armor = entity_armor
	_arrows = arrows
	return maxf(drop, 0.0)


# Whether the game may know the entity's effects. A player overrides it.
func _effects_known() -> bool:
	return true


# The effects as [member effects] gives them, the ticks left counted from the last WORLD's tick.
func _effects_now() -> Variant:
	if _effects == null or not Minecraft.has_server_values() or not _effects_known():
		return null
	var now := Minecraft._world.tick
	var sent: Dictionary[StringName, Vector2i] = _effects
	var effects_now: Dictionary[StringName, Dictionary] = {}
	for id: StringName in sent:
		var effect: Vector2i = sent[id]
		# The server sends the amplifier, so level 256 fits in its byte.
		effects_now[id] = {&"level": effect.x + 1, &"ticks_left": -1 if effect.y == -1 else maxi(effect.y - now, 0)}
	return effects_now
