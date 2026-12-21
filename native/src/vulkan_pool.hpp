#pragma once

#include "unique_fd.hpp"

#include <godot_cpp/classes/rendering_device.hpp>
#include <godot_cpp/variant/packed_byte_array.hpp>
#include <godot_cpp/variant/packed_int64_array.hpp>
#include <godot_cpp/variant/rid.hpp>
#include <godot_cpp/variant/string.hpp>

// Every Vulkan call goes through Godot's own loader, so the library links against no Vulkan.
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>

#include <cstdint>
#include <deque>
#include <memory>
#include <mutex>
#include <span>
#include <utility>
#include <vector>

// [P] A game's shared images on Vulkan: for each slot an image in each of the pool's formats, whose memory Minecraft's GL imports
// by its file descriptor, and the fences that say when the GPU has finished a copy.
class VulkanPool {
public:
    // Makes the pool on Godot's own device, or returns null and says why in failure.
    [[nodiscard]] static std::unique_ptr<VulkanPool> m_create(godot::RenderingDevice &device, int slots,
            std::span<const godot::RenderingDevice::DataFormat> formats, int width, int height, godot::String &failure);
    // The device UUID, then the driver UUID, of Godot's GPU, as GL_EXT_memory_object_fd gives Minecraft's. Empty, with the reason in
    // failure, when Godot's GPU cannot export memory as file descriptors.
    [[nodiscard]] static godot::PackedByteArray m_adapterId(godot::RenderingDevice &device, godot::String &failure);

    VulkanPool(const VulkanPool &) = delete;
    VulkanPool &operator=(const VulkanPool &) = delete;
    // Godot may still hold copies into the images, and views of them, so the images go only once it has run and freed both.
    ~VulkanPool();

    // Each slot's colour file descriptor, then its depth one, as numbers in this process.
    [[nodiscard]] godot::PackedInt64Array m_handles() const;
    // What GL's import of an image in each format asks for: its dedicated allocation's size.
    [[nodiscard]] godot::PackedInt64Array m_memoryBytes() const { return m_memory_bytes; }
    // The RenderingDevice texture of image 2 * slot (colour) or 2 * slot + 1 (depth).
    [[nodiscard]] godot::RID m_texture(int image) const { return m_images[static_cast<std::size_t>(image)].m_texture; }
    // Called on the render thread once the frame that carries a copy is submitted: the returned value passes when the GPU has run it.
    [[nodiscard]] std::uint64_t m_markSubmitted();
    // Waits at most timeout_ms for value to pass. Only one thread may wait.
    [[nodiscard]] bool m_awaitGpu(std::uint64_t value, int timeout_ms);
    // The descriptors are no longer needed once Minecraft has pulled them.
    void m_closeHandles();

private:
    // The Vulkan loader Godot already loaded, held open while the pool calls into it.
    class Loader {
    public:
        Loader();
        Loader(const Loader &) = delete;
        Loader &operator=(const Loader &) = delete;
        ~Loader();

        [[nodiscard]] PFN_vkGetInstanceProcAddr m_getInstanceProcAddr() const;

    private:
        void *m_library = nullptr;
    };

    struct Functions {
        PFN_vkGetPhysicalDeviceMemoryProperties m_getPhysicalDeviceMemoryProperties = nullptr;
        PFN_vkCreateImage m_createImage = nullptr;
        PFN_vkDestroyImage m_destroyImage = nullptr;
        PFN_vkGetImageMemoryRequirements m_getImageMemoryRequirements = nullptr;
        PFN_vkAllocateMemory m_allocateMemory = nullptr;
        PFN_vkFreeMemory m_freeMemory = nullptr;
        PFN_vkBindImageMemory m_bindImageMemory = nullptr;
        PFN_vkGetMemoryFdKHR m_getMemoryFd = nullptr;
        PFN_vkCreateFence m_createFence = nullptr;
        PFN_vkDestroyFence m_destroyFence = nullptr;
        PFN_vkWaitForFences m_waitForFences = nullptr;
        PFN_vkGetFenceStatus m_getFenceStatus = nullptr;
        PFN_vkQueueSubmit m_queueSubmit = nullptr;
        PFN_vkQueueWaitIdle m_queueWaitIdle = nullptr;
    };

    struct Image {
        VkImage m_image = VK_NULL_HANDLE;
        VkDeviceMemory m_memory = VK_NULL_HANDLE;
        UniqueFd m_fd;
        godot::RID m_texture;
    };

    explicit VulkanPool(godot::RenderingDevice &device) : m_device(device) {}

    [[nodiscard]] bool m_load(PFN_vkGetInstanceProcAddr getInstanceProcAddr, VkInstance instance);

    godot::RenderingDevice &m_device;
    Loader m_loader;
    Functions m_vk;
    VkDevice m_vk_device = VK_NULL_HANDLE;
    VkQueue m_queue = VK_NULL_HANDLE;
    std::vector<Image> m_images;
    godot::PackedInt64Array m_memory_bytes;
    // Reading it back starts a frame and waits for Godot's GPU work.
    godot::RID m_flush_buffer;
    // Guards the fences, which the render thread adds and the waiting thread destroys once they signalled.
    std::mutex m_fences_lock;
    std::deque<std::pair<std::uint64_t, VkFence>> m_fences;
    std::uint64_t m_fence_value = 0;
    std::uint64_t m_completed_value = 0;
};
