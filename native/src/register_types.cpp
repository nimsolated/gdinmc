#include "shared_pictures.hpp"

#include <gdextension_interface.h>
#include <godot_cpp/core/class_db.hpp>
#include <godot_cpp/godot.hpp>

namespace {

void initializeModule(godot::ModuleInitializationLevel level) {
    if (level == godot::MODULE_INITIALIZATION_LEVEL_SCENE) {
        GDREGISTER_CLASS(GDinMCSharedPictures);
    }
}

void uninitializeModule(godot::ModuleInitializationLevel) {
}

} // namespace

// The entry point share.cfg names.
extern "C" GDExtensionBool GDE_EXPORT gdinmc_share_init(GDExtensionInterfaceGetProcAddress get_proc_address,
        GDExtensionClassLibraryPtr library, GDExtensionInitialization *initialization) {
    godot::GDExtensionBinding::InitObject init_object(get_proc_address, library, initialization);
    init_object.register_initializer(initializeModule);
    init_object.register_terminator(uninitializeModule);
    init_object.set_minimum_library_initialization_level(godot::MODULE_INITIALIZATION_LEVEL_SCENE);
    return init_object.init();
}
