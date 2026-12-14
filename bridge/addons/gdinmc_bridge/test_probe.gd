@tool
extends Node

## Only in GDinMC's client test run, which sets GDINMC_TEST=1. Gives the editor a text
## field in its toolbar and keeps the editor drawing.

var text_field := LineEdit.new()


func _init() -> void:
	text_field.custom_minimum_size.x = 120
	text_field.placeholder_text = "GDinMC test"


func _process(_delta: float) -> void:
	# Keeps the editor drawing, so frames come whenever the mod asks for them.
	text_field.queue_redraw()
