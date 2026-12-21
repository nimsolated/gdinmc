#include "vulkan_pool.hpp"

#include <dlfcn.h>

#include <algorithm>
#include <bit>
#include <cstring>

using godot::RenderingDevice;
using godot::RID;
using godot::String;

namespace {

// Godot loaded it already, so opening it only takes another reference.
constexpr const char *VULKAN_LIBRARY = "libvulkan.so.1";
// More than Godot's longest frame queue, 3. Godot destroys a freed texture's view when the frame that freed it comes round again,
// and each read-back ends a frame and waits for the GPU.
constexpr int FLUSHES_BEFORE_THE_IMAGES_GO = 4;
constexpr std::uint64_t NANOSECONDS_PER_MILLISECOND = 1'000'000;

[[nodiscard]] String vkFailure(const char *call, VkResult result) {
    return godot::vformat("%s failed with VkResult %d", call, static_cast<int64_t>(result));
}

// The formats a pool takes: a picture's colour, and its distances as floats. UNDEFINED for any other.
[[nodiscard]] VkFormat vkFormat(RenderingDevice::DataFormat format) {
    switch (format) {
    case RenderingDevice::DATA_FORMAT_R8G8B8A8_UNORM:
        return VK_FORMAT_R8G8B8A8_UNORM;
    case RenderingDevice::DATA_FORMAT_R32_SFLOAT:
        return VK_FORMAT_R32_SFLOAT;
    default:
        return VK_FORMAT_UNDEFINED;
    }
}

template <typename Handle>
[[nodiscard]] Handle driverResource(RenderingDevice &device, RenderingDevice::DriverResource resource) {
    return std::bit_cast<Handle>(device.get_driver_resource(resource, RID(), 0));
}

template <typename Function>
[[nodiscard]] bool loadDevice(Function &function, PFN_vkGetDeviceProcAddr getDeviceProcAddr, VkDevice device, const char *name) {
    function = reinterpret_cast<Function>(getDeviceProcAddr(device, name));
    return function != nullptr;
}

[[nodiscard]] bool hasExtension(PFN_vkEnumerateDeviceExtensionProperties enumerate, VkPhysicalDevice physical, const char *name) {
    std::uint32_t count = 0;
    if (enumerate(physical, nullptr, &count, nullptr) != VK_SUCCESS) {
        return false;
    }
    std::vector<VkExtensionProperties> extensions(count);
    if (enumerate(physical, nullptr, &count, extensions.data()) != VK_SUCCESS) {
        return false;
    }
    return std::ranges::any_of(extensions, [name](const VkExtensionProperties &extension) { return std::strcmp(extension.extensionName, name) == 0; });
}

} // namespace

VulkanPool::Loader::Loader() : m_library(dlopen(VULKAN_LIBRARY, RTLD_NOW | RTLD_LOCAL)) {}

VulkanPool::Loader::~Loader() {
    if (m_library != nullptr) {
        dlclose(m_library);
    }
}

PFN_vkGetInstanceProcAddr VulkanPool::Loader::m_getInstanceProcAddr() const {
    return m_library == nullptr ? nullptr : std::bit_cast<PFN_vkGetInstanceProcAddr>(dlsym(m_library, "vkGetInstanceProcAddr"));
}

godot::PackedByteArray VulkanPool::m_adapterId(RenderingDevice &device, String &failure) {
    const Loader loader;
    const PFN_vkGetInstanceProcAddr getInstanceProcAddr = loader.m_getInstanceProcAddr();
    const auto instance = driverResource<VkInstance>(device, RenderingDevice::DRIVER_RESOURCE_TOPMOST_OBJECT);
    const auto physical = driverResource<VkPhysicalDevice>(device, RenderingDevice::DRIVER_RESOURCE_PHYSICAL_DEVICE);
    if (getInstanceProcAddr == nullptr || instance == nullptr || physical == nullptr) {
        failure = "Godot gave no Vulkan device";
        return {};
    }
    auto getProperties = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties2>(getInstanceProcAddr(instance, "vkGetPhysicalDeviceProperties2"));
    if (getProperties == nullptr) {
        // A Vulkan 1.0 instance has it only by its extension's name.
        getProperties = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties2>(getInstanceProcAddr(instance, "vkGetPhysicalDeviceProperties2KHR"));
    }
    const auto enumerate =
            reinterpret_cast<PFN_vkEnumerateDeviceExtensionProperties>(getInstanceProcAddr(instance, "vkEnumerateDeviceExtensionProperties"));
    if (getProperties == nullptr || enumerate == nullptr) {
        failure = "Godot's Vulkan cannot say which GPU it draws on";
        return {};
    }
    // Godot enables the extension whenever the GPU has it.
    if (!hasExtension(enumerate, physical, VK_KHR_EXTERNAL_MEMORY_FD_EXTENSION_NAME)) {
        failure = "The game's GPU cannot export Vulkan memory as file descriptors";
        return {};
    }
    VkPhysicalDeviceIDProperties ids{};
    ids.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ID_PROPERTIES;
    VkPhysicalDeviceProperties2 properties{};
    properties.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2;
    properties.pNext = &ids;
    getProperties(physical, &properties);
    godot::PackedByteArray bytes;
    bytes.resize(2 * VK_UUID_SIZE);
    std::memcpy(bytes.ptrw(), ids.deviceUUID, VK_UUID_SIZE);
    std::memcpy(bytes.ptrw() + VK_UUID_SIZE, ids.driverUUID, VK_UUID_SIZE);
    return bytes;
}

std::unique_ptr<VulkanPool> VulkanPool::m_create(RenderingDevice &device, int slots, std::span<const RenderingDevice::DataFormat> formats,
        int width, int height, String &failure) {
    std::unique_ptr<VulkanPool> pool(new VulkanPool(device));
    // First, so the destructor can flush whatever a failure below leaves.
    pool->m_flush_buffer = device.storage_buffer_create(4);
    const PFN_vkGetInstanceProcAddr getInstanceProcAddr = pool->m_loader.m_getInstanceProcAddr();
    const auto instance = driverResource<VkInstance>(device, RenderingDevice::DRIVER_RESOURCE_TOPMOST_OBJECT);
    const auto physical = driverResource<VkPhysicalDevice>(device, RenderingDevice::DRIVER_RESOURCE_PHYSICAL_DEVICE);
    pool->m_vk_device = driverResource<VkDevice>(device, RenderingDevice::DRIVER_RESOURCE_LOGICAL_DEVICE);
    pool->m_queue = driverResource<VkQueue>(device, RenderingDevice::DRIVER_RESOURCE_COMMAND_QUEUE);
    if (getInstanceProcAddr == nullptr || instance == nullptr || physical == nullptr || pool->m_vk_device == nullptr || pool->m_queue == nullptr) {
        failure = "Godot gave no Vulkan device or queue";
        return nullptr;
    }
    if (!pool->m_load(getInstanceProcAddr, instance)) {
        failure = "Godot's Vulkan device lacks a function the pool calls, such as vkGetMemoryFdKHR";
        return nullptr;
    }
    VkPhysicalDeviceMemoryProperties memory_types{};
    pool->m_vk.m_getPhysicalDeviceMemoryProperties(physical, &memory_types);

    VkExternalMemoryImageCreateInfo external{};
    external.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
    external.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_FD_BIT;
    VkImageCreateInfo info{};
    info.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    info.pNext = &external;
    info.imageType = VK_IMAGE_TYPE_2D;
    info.extent = {static_cast<std::uint32_t>(width), static_cast<std::uint32_t>(height), 1};
    info.mipLevels = 1;
    info.arrayLayers = 1;
    info.samples = VK_SAMPLE_COUNT_1_BIT;
    info.tiling = VK_IMAGE_TILING_OPTIMAL;
    info.usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
    info.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    info.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;

    for (const RenderingDevice::DataFormat format : formats) {
        if (vkFormat(format) == VK_FORMAT_UNDEFINED) {
            failure = godot::vformat("A pool cannot share images in data format %d", static_cast<int64_t>(format));
            return nullptr;
        }
    }

    pool->m_images.resize(static_cast<std::size_t>(slots) * formats.size());
    const Functions &vk = pool->m_vk;
    for (std::size_t index = 0; index < pool->m_images.size(); ++index) {
        Image &image = pool->m_images[index];
        const RenderingDevice::DataFormat format = formats[index % formats.size()];
        info.format = vkFormat(format);
        VkResult result = vk.m_createImage(pool->m_vk_device, &info, nullptr, &image.m_image);
        if (result != VK_SUCCESS) {
            failure = vkFailure("vkCreateImage", result);
            return nullptr;
        }
        VkMemoryRequirements requirements{};
        vk.m_getImageMemoryRequirements(pool->m_vk_device, image.m_image, &requirements);
        std::uint32_t type = 0;
        while (type < memory_types.memoryTypeCount && ((requirements.memoryTypeBits & (1u << type)) == 0
                || (memory_types.memoryTypes[type].propertyFlags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) == 0)) {
            ++type;
        }
        if (type == memory_types.memoryTypeCount) {
            failure = "The game's GPU has no device memory for a shared image";
            return nullptr;
        }
        // GL imports a dedicated allocation as one image, so the memory holds only this one.
        VkMemoryDedicatedAllocateInfo dedicated{};
        dedicated.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
        dedicated.image = image.m_image;
        VkExportMemoryAllocateInfo exported{};
        exported.sType = VK_STRUCTURE_TYPE_EXPORT_MEMORY_ALLOCATE_INFO;
        exported.pNext = &dedicated;
        exported.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_FD_BIT;
        VkMemoryAllocateInfo allocate{};
        allocate.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
        allocate.pNext = &exported;
        allocate.allocationSize = requirements.size;
        allocate.memoryTypeIndex = type;
        result = vk.m_allocateMemory(pool->m_vk_device, &allocate, nullptr, &image.m_memory);
        if (result != VK_SUCCESS) {
            failure = vkFailure("vkAllocateMemory", result);
            return nullptr;
        }
        result = vk.m_bindImageMemory(pool->m_vk_device, image.m_image, image.m_memory, 0);
        if (result != VK_SUCCESS) {
            failure = vkFailure("vkBindImageMemory", result);
            return nullptr;
        }
        // SHARE_POOL carries one size for each format.
        const auto bytes = static_cast<std::int64_t>(requirements.size);
        if (index < formats.size()) {
            pool->m_memory_bytes.push_back(bytes);
        } else if (pool->m_memory_bytes[static_cast<int64_t>(index % formats.size())] != bytes) {
            failure = "The game's GPU sizes the pool's images of one format unlike each other";
            return nullptr;
        }
        VkMemoryGetFdInfoKHR exporting{};
        exporting.sType = VK_STRUCTURE_TYPE_MEMORY_GET_FD_INFO_KHR;
        exporting.memory = image.m_memory;
        exporting.handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_FD_BIT;
        int fd = -1;
        result = vk.m_getMemoryFd(pool->m_vk_device, &exporting, &fd);
        if (result != VK_SUCCESS) {
            failure = vkFailure("vkGetMemoryFdKHR", result);
            return nullptr;
        }
        image.m_fd = UniqueFd(fd);
        image.m_texture = device.texture_create_from_extension(RenderingDevice::TEXTURE_TYPE_2D, format,
                RenderingDevice::TEXTURE_SAMPLES_1, RenderingDevice::TEXTURE_USAGE_COLOR_ATTACHMENT_BIT | RenderingDevice::TEXTURE_USAGE_CAN_COPY_TO_BIT,
                std::bit_cast<std::uint64_t>(image.m_image), static_cast<std::uint64_t>(width), static_cast<std::uint64_t>(height), 1, 1, 1);
        if (!image.m_texture.is_valid()) {
            failure = "Godot refused the shared image as a texture";
            return nullptr;
        }
    }
    return pool;
}

VulkanPool::~VulkanPool() {
    for (const Image &image : m_images) {
        if (image.m_texture.is_valid()) {
            m_device.free_rid(image.m_texture);
        }
    }
    if (m_flush_buffer.is_valid()) {
        for (int flush = 0; flush < FLUSHES_BEFORE_THE_IMAGES_GO; ++flush) {
            (void)m_device.buffer_get_data(m_flush_buffer, 0, 0);
        }
        m_device.free_rid(m_flush_buffer);
    }
    // The GPU is idle now, so no fence is pending and no copy reads or writes the images.
    if (m_vk.m_destroyFence != nullptr) {
        for (const auto &[value, fence] : m_fences) {
            m_vk.m_destroyFence(m_vk_device, fence, nullptr);
        }
    }
    for (const Image &image : m_images) {
        if (image.m_image != VK_NULL_HANDLE && m_vk.m_destroyImage != nullptr) {
            m_vk.m_destroyImage(m_vk_device, image.m_image, nullptr);
        }
        // Minecraft's import keeps the memory itself alive until GL drops it.
        if (image.m_memory != VK_NULL_HANDLE && m_vk.m_freeMemory != nullptr) {
            m_vk.m_freeMemory(m_vk_device, image.m_memory, nullptr);
        }
    }
}

bool VulkanPool::m_load(PFN_vkGetInstanceProcAddr getInstanceProcAddr, VkInstance instance) {
    m_vk.m_getPhysicalDeviceMemoryProperties =
            reinterpret_cast<PFN_vkGetPhysicalDeviceMemoryProperties>(getInstanceProcAddr(instance, "vkGetPhysicalDeviceMemoryProperties"));
    const auto getDeviceProcAddr = reinterpret_cast<PFN_vkGetDeviceProcAddr>(getInstanceProcAddr(instance, "vkGetDeviceProcAddr"));
    if (m_vk.m_getPhysicalDeviceMemoryProperties == nullptr || getDeviceProcAddr == nullptr) {
        return false;
    }
    // Every one, so a missing function shows here and not as a null call later.
    const bool loaded[] = {
        loadDevice(m_vk.m_createImage, getDeviceProcAddr, m_vk_device, "vkCreateImage"),
        loadDevice(m_vk.m_destroyImage, getDeviceProcAddr, m_vk_device, "vkDestroyImage"),
        loadDevice(m_vk.m_getImageMemoryRequirements, getDeviceProcAddr, m_vk_device, "vkGetImageMemoryRequirements"),
        loadDevice(m_vk.m_allocateMemory, getDeviceProcAddr, m_vk_device, "vkAllocateMemory"),
        loadDevice(m_vk.m_freeMemory, getDeviceProcAddr, m_vk_device, "vkFreeMemory"),
        loadDevice(m_vk.m_bindImageMemory, getDeviceProcAddr, m_vk_device, "vkBindImageMemory"),
        loadDevice(m_vk.m_getMemoryFd, getDeviceProcAddr, m_vk_device, "vkGetMemoryFdKHR"),
        loadDevice(m_vk.m_createFence, getDeviceProcAddr, m_vk_device, "vkCreateFence"),
        loadDevice(m_vk.m_destroyFence, getDeviceProcAddr, m_vk_device, "vkDestroyFence"),
        loadDevice(m_vk.m_waitForFences, getDeviceProcAddr, m_vk_device, "vkWaitForFences"),
        loadDevice(m_vk.m_getFenceStatus, getDeviceProcAddr, m_vk_device, "vkGetFenceStatus"),
        loadDevice(m_vk.m_queueSubmit, getDeviceProcAddr, m_vk_device, "vkQueueSubmit"),
        loadDevice(m_vk.m_queueWaitIdle, getDeviceProcAddr, m_vk_device, "vkQueueWaitIdle"),
    };
    return std::ranges::all_of(loaded, [](bool each) { return each; });
}

godot::PackedInt64Array VulkanPool::m_handles() const {
    godot::PackedInt64Array handles;
    for (const Image &image : m_images) {
        handles.push_back(image.m_fd.m_get());
    }
    return handles;
}

std::uint64_t VulkanPool::m_markSubmitted() {
    VkFenceCreateInfo info{};
    info.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
    VkFence fence = VK_NULL_HANDLE;
    const std::lock_guard lock(m_fences_lock);
    ++m_fence_value;
    if (m_vk.m_createFence(m_vk_device, &info, nullptr, &fence) == VK_SUCCESS) {
        // An empty submission signals its fence once all work submitted before it has run, the frame with the copies included.
        if (m_vk.m_queueSubmit(m_queue, 0, nullptr, fence) == VK_SUCCESS) {
            m_fences.emplace_back(m_fence_value, fence);
            return m_fence_value;
        }
        m_vk.m_destroyFence(m_vk_device, fence, nullptr);
    }
    // The worker waits for the value in a loop, so it must pass. Godot submits on this thread too, so the queue is free to wait on.
    (void)m_vk.m_queueWaitIdle(m_queue);
    m_completed_value = m_fence_value;
    return m_fence_value;
}

bool VulkanPool::m_awaitGpu(std::uint64_t value, int timeout_ms) {
    VkFence fence = VK_NULL_HANDLE;
    {
        const std::lock_guard lock(m_fences_lock);
        if (value <= m_completed_value) {
            return true;
        }
        for (const auto &[fence_value, each] : m_fences) {
            if (fence_value == value) {
                fence = each;
                break;
            }
        }
    }
    // Only this thread destroys fences, so the one found stays while it waits without the lock.
    if (fence == VK_NULL_HANDLE
            || m_vk.m_waitForFences(m_vk_device, 1, &fence, VK_TRUE, static_cast<std::uint64_t>(timeout_ms) * NANOSECONDS_PER_MILLISECOND) != VK_SUCCESS) {
        return false;
    }
    const std::lock_guard lock(m_fences_lock);
    // Work before this fence has run, but Vulkan does not promise an earlier fence is set yet, and only a set one may go.
    while (!m_fences.empty() && m_fences.front().first <= value && m_vk.m_getFenceStatus(m_vk_device, m_fences.front().second) == VK_SUCCESS) {
        m_vk.m_destroyFence(m_vk_device, m_fences.front().second, nullptr);
        m_fences.pop_front();
    }
    m_completed_value = std::max(m_completed_value, value);
    return true;
}

void VulkanPool::m_closeHandles() {
    for (Image &image : m_images) {
        image.m_fd.m_reset();
    }
}
