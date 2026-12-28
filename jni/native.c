#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdarg.h>
#include <string.h>
#include <stdint.h>
#include <time.h>
#include <sys/mman.h>
#include <fcntl.h>
#include <android/native_window_jni.h>
#define VK_USE_PLATFORM_ANDROID_KHR
#include <vulkan/vulkan.h>
static const uint32_t SPV[] =
#include "hash.inc"
;
static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e3 + t.tv_nsec / 1e6; }
#define JFN(r, n) JNIEXPORT r JNICALL Java_dev_everpal_test_N_##n

/* Result text: one line per fact, a line starting with "FAIL " marks a failure. */
typedef struct { char b[4096]; size_t n; } Out;
static void say(Out *o, const char *f, ...) {
    va_list a; va_start(a, f);
    int k = vsnprintf(o->b + o->n, sizeof o->b - o->n, f, a); va_end(a);
    if (k > 0) { o->n += k; if (o->n > sizeof o->b - 2) o->n = sizeof o->b - 2; o->b[o->n++] = '\n'; o->b[o->n] = 0; }
}
#define VK(call) do { VkResult r_ = (call); if (r_ < 0) { say(o, "FAIL %s = %d", #call, r_); goto out; } } while (0)

static void vkrun(Out *o, ANativeWindow *win) {
    VkInstance in = 0; VkPhysicalDevice pd = 0; VkDevice d = 0; VkQueue q = 0; VkCommandPool cp = 0; VkCommandBuffer cb = 0; VkFence fe = 0;
    VkBuffer buf = 0; VkDeviceMemory mem = 0; VkDescriptorSetLayout dl = 0; VkPipelineLayout pl = 0; VkShaderModule sm = 0; VkPipeline pi = 0; VkDescriptorPool dp = 0;
    VkSurfaceKHR su = 0; VkSwapchainKHR sc = 0; VkSemaphore s1 = 0; VkSemaphore s2[8] = {0};
    const uint32_t N = 1u << 20;
    uint32_t iv = 0; vkEnumerateInstanceVersion(&iv);
    VkApplicationInfo ai = { VK_STRUCTURE_TYPE_APPLICATION_INFO, 0, "everpal", 1, "everpal", 1, VK_API_VERSION_1_1 };
    const char *ie[] = { "VK_KHR_surface", "VK_KHR_android_surface" };
    VkInstanceCreateInfo ic = { VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, 0, 0, &ai, 0, 0, 2, ie };
    VK(vkCreateInstance(&ic, 0, &in));
    uint32_t n = 1; VK(vkEnumeratePhysicalDevices(in, &n, &pd));
    if (!n) { say(o, "FAIL no Vulkan GPU"); goto out; }
    VkPhysicalDeviceDriverProperties dr = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES };
    VkPhysicalDeviceProperties2 p2 = { VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &dr };
    vkGetPhysicalDeviceProperties2(pd, &p2);
    uint32_t av = p2.properties.apiVersion;
    say(o, "GPU %s, Vulkan %u.%u.%u, driver %s %s", p2.properties.deviceName, VK_VERSION_MAJOR(av), VK_VERSION_MINOR(av), VK_VERSION_PATCH(av), dr.driverName, dr.driverInfo);
    n = 0; vkEnumerateDeviceExtensionProperties(pd, 0, &n, 0); say(o, "%u device extensions", n);
    VkQueueFamilyProperties qf[8]; n = 8; vkGetPhysicalDeviceQueueFamilyProperties(pd, &n, qf);
    uint32_t fam = 0; while (fam < n && (qf[fam].queueFlags & 3) != 3) fam++;
    if (fam == n) { say(o, "FAIL no graphics+compute queue"); goto out; }
    float pr = 1; VkDeviceQueueCreateInfo qc = { VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, 0, 0, fam, 1, &pr };
    const char *de[] = { "VK_KHR_swapchain" };
    VkDeviceCreateInfo dc = { VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, 0, 0, 1, &qc, 0, 0, 1, de, 0 };
    VK(vkCreateDevice(pd, &dc, 0, &d)); vkGetDeviceQueue(d, fam, 0, &q);
    VkCommandPoolCreateInfo pc = { VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, 0, VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT, fam };
    VK(vkCreateCommandPool(d, &pc, 0, &cp));
    VkCommandBufferAllocateInfo ca = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, 0, cp, 0, 1 }; VK(vkAllocateCommandBuffers(d, &ca, &cb));
    VkFenceCreateInfo fc = { VK_STRUCTURE_TYPE_FENCE_CREATE_INFO }; VK(vkCreateFence(d, &fc, 0, &fe));

    /* compute, checked against the CPU */
    VkBufferCreateInfo bc = { VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, 0, 0, N * 4, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT }; VK(vkCreateBuffer(d, &bc, 0, &buf));
    VkMemoryRequirements mr; vkGetBufferMemoryRequirements(d, buf, &mr);
    VkPhysicalDeviceMemoryProperties mp; vkGetPhysicalDeviceMemoryProperties(pd, &mp);
    uint32_t mt = 0; while (mt < mp.memoryTypeCount && !((mr.memoryTypeBits >> mt & 1) && (mp.memoryTypes[mt].propertyFlags & 6) == 6)) mt++;
    if (mt == mp.memoryTypeCount) { say(o, "FAIL no host-visible coherent memory"); goto out; }
    VkMemoryAllocateInfo ma = { VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, 0, mr.size, mt }; VK(vkAllocateMemory(d, &ma, 0, &mem)); VK(vkBindBufferMemory(d, buf, mem, 0));
    uint32_t *v; VK(vkMapMemory(d, mem, 0, VK_WHOLE_SIZE, 0, (void **)&v));
    VkDescriptorSetLayoutBinding lb = { 0, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT };
    VkDescriptorSetLayoutCreateInfo lc = { VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, 0, 0, 1, &lb }; VK(vkCreateDescriptorSetLayout(d, &lc, 0, &dl));
    VkPushConstantRange rg = { VK_SHADER_STAGE_COMPUTE_BIT, 0, 4 };
    VkPipelineLayoutCreateInfo plc = { VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, 0, 0, 1, &dl, 1, &rg }; VK(vkCreatePipelineLayout(d, &plc, 0, &pl));
    VkShaderModuleCreateInfo sc1 = { VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, 0, 0, sizeof SPV, SPV }; VK(vkCreateShaderModule(d, &sc1, 0, &sm));
    VkComputePipelineCreateInfo cc = { VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO, 0, 0, { VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, 0, 0, VK_SHADER_STAGE_COMPUTE_BIT, sm, "main", 0 }, pl, 0, 0 };
    VK(vkCreateComputePipelines(d, 0, 1, &cc, 0, &pi));
    VkDescriptorPoolSize ps = { VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1 }; VkDescriptorPoolCreateInfo dpc = { VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, 0, 0, 1, 1, &ps }; VK(vkCreateDescriptorPool(d, &dpc, 0, &dp));
    VkDescriptorSet ds; VkDescriptorSetAllocateInfo da = { VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, 0, dp, 1, &dl }; VK(vkAllocateDescriptorSets(d, &da, &ds));
    VkDescriptorBufferInfo bi = { buf, 0, VK_WHOLE_SIZE }; VkWriteDescriptorSet w = { VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, 0, ds, 0, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 0, &bi, 0 }; vkUpdateDescriptorSets(d, 1, &w, 0, 0);
    VkCommandBufferBeginInfo cbi = { VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO };
    double t0 = now(); int rounds = 60; long wrong = 0;
    for (uint32_t r = 0; r < (uint32_t)rounds; r++) {
        VK(vkBeginCommandBuffer(cb, &cbi));
        vkCmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pi); vkCmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, 1, &ds, 0, 0);
        vkCmdPushConstants(cb, pl, VK_SHADER_STAGE_COMPUTE_BIT, 0, 4, &r); vkCmdDispatch(cb, N / 64, 1, 1);
        VkMemoryBarrier hb = { VK_STRUCTURE_TYPE_MEMORY_BARRIER, 0, VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_HOST_READ_BIT };
        vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &hb, 0, 0, 0, 0);
        VK(vkEndCommandBuffer(cb));
        VkSubmitInfo si = { VK_STRUCTURE_TYPE_SUBMIT_INFO, 0, 0, 0, 0, 1, &cb }; VK(vkQueueSubmit(q, 1, &si, fe));
        VkResult wr = vkWaitForFences(d, 1, &fe, 1, 10000000000ull); if (wr != VK_SUCCESS) { say(o, "FAIL GPU did not finish, code %d", wr); goto out; }
        VK(vkResetFences(d, 1, &fe));
        for (uint32_t i = r; i < N; i += 997) { uint32_t x = i ^ r; for (int k = 0; k < 64; k++) { x ^= x << 13; x ^= x >> 17; x ^= x << 5; x += i; } if (x != v[i]) wrong++; }
    }
    say(o, "%scompute: %d rounds in %.0f ms, %ld wrong values", wrong ? "FAIL " : "", rounds, now() - t0, wrong);

    /* swapchain: clear and present, no shaders */
    if (!win) { say(o, "FAIL no window for the Vulkan screen test"); goto out; }
    VkAndroidSurfaceCreateInfoKHR ac = { VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR, 0, 0, win }; VK(vkCreateAndroidSurfaceKHR(in, &ac, 0, &su));
    VkBool32 can = 0; VK(vkGetPhysicalDeviceSurfaceSupportKHR(pd, fam, su, &can)); if (!can) { say(o, "FAIL queue cannot present"); goto out; }
    VkSurfaceCapabilitiesKHR cap; VK(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(pd, su, &cap));
    VkSurfaceFormatKHR sf[32]; n = 32; VK(vkGetPhysicalDeviceSurfaceFormatsKHR(pd, su, &n, sf)); if (!n) { say(o, "FAIL no surface formats"); goto out; }
    uint32_t cnt = cap.minImageCount + 1; if (cap.maxImageCount && cnt > cap.maxImageCount) cnt = cap.maxImageCount;
    VkCompositeAlphaFlagBitsKHR al = cap.supportedCompositeAlpha & -cap.supportedCompositeAlpha;
    VkSwapchainCreateInfoKHR swc = { VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR, 0, 0, su, cnt, sf[0].format, sf[0].colorSpace, cap.currentExtent, 1, VK_IMAGE_USAGE_TRANSFER_DST_BIT, VK_SHARING_MODE_EXCLUSIVE, 0, 0, cap.currentTransform, al, VK_PRESENT_MODE_FIFO_KHR, 1, 0 };
    VK(vkCreateSwapchainKHR(d, &swc, 0, &sc));
    VkImage im[8]; n = 8; VK(vkGetSwapchainImagesKHR(d, sc, &n, im));
    VkSemaphoreCreateInfo sec = { VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO }; VK(vkCreateSemaphore(d, &sec, 0, &s1)); for (uint32_t i = 0; i < n; i++) VK(vkCreateSemaphore(d, &sec, 0, &s2[i]));
    t0 = now(); int frames = 180;
    for (int f = 0; f < frames; f++) {
        uint32_t ix; VK(vkAcquireNextImageKHR(d, sc, 2000000000ull, s1, 0, &ix));
        VK(vkBeginCommandBuffer(cb, &cbi));
        VkImageSubresourceRange sr = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 };
        VkImageMemoryBarrier b1 = { VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, 0, 0, VK_ACCESS_TRANSFER_WRITE_BIT, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, ~0u, ~0u, im[ix], sr };
        vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, 0, 0, 0, 1, &b1);
        float p = f / (float)frames; VkClearColorValue col = { { p < .33f ? 1 : 0, p >= .33f && p < .66f ? 1 : 0, p >= .66f ? 1 : 0, 1 } };
        vkCmdClearColorImage(cb, im[ix], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &col, 1, &sr);
        VkImageMemoryBarrier b2 = b1; b2.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT; b2.dstAccessMask = 0; b2.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL; b2.newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
        vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, 0, 0, 0, 0, 1, &b2);
        VK(vkEndCommandBuffer(cb));
        VkPipelineStageFlags ws = VK_PIPELINE_STAGE_TRANSFER_BIT; VkSubmitInfo si = { VK_STRUCTURE_TYPE_SUBMIT_INFO, 0, 1, &s1, &ws, 1, &cb, 1, &s2[ix] }; VK(vkQueueSubmit(q, 1, &si, fe));
        VkPresentInfoKHR pri = { VK_STRUCTURE_TYPE_PRESENT_INFO_KHR, 0, 1, &s2[ix], 1, &sc, &ix, 0 }; VK(vkQueuePresentKHR(q, &pri));
        VK(vkWaitForFences(d, 1, &fe, 1, 5000000000ull)); VK(vkResetFences(d, 1, &fe));
    }
    say(o, "screen: %ux%u format %d, %.0f fps", cap.currentExtent.width, cap.currentExtent.height, sf[0].format, frames * 1000 / (now() - t0));
out:
    if (d) {
        vkDeviceWaitIdle(d);
        if (sc) vkDestroySwapchainKHR(d, sc, 0);
        if (s1) vkDestroySemaphore(d, s1, 0);
        for (int i = 0; i < 8; i++) if (s2[i]) vkDestroySemaphore(d, s2[i], 0);
        if (dp) vkDestroyDescriptorPool(d, dp, 0);
        if (pi) vkDestroyPipeline(d, pi, 0);
        if (sm) vkDestroyShaderModule(d, sm, 0);
        if (pl) vkDestroyPipelineLayout(d, pl, 0);
        if (dl) vkDestroyDescriptorSetLayout(d, dl, 0);
        if (buf) vkDestroyBuffer(d, buf, 0);
        if (mem) vkFreeMemory(d, mem, 0);
        if (fe) vkDestroyFence(d, fe, 0);
        if (cp) vkDestroyCommandPool(d, cp, 0);
        vkDestroyDevice(d, 0);
    }
    if (su) vkDestroySurfaceKHR(in, su, 0);
    if (in) vkDestroyInstance(in, 0);
}
JFN(jstring, vulkan)(JNIEnv *e, jclass c, jobject surface) {
    Out *o = calloc(1, sizeof *o); ANativeWindow *w = surface ? ANativeWindow_fromSurface(e, surface) : 0;
    vkrun(o, w); if (w) ANativeWindow_release(w);
    jstring s = (*e)->NewStringUTF(e, o->b); free(o); return s;
}

/* xorshift page fill. Odd pages are a repeated word so zram compresses about 2:1, like real app data. */
static void fill(uint64_t *p, size_t bytes, uint64_t s) {
    for (size_t pg = 0; pg < bytes / 4096; pg++) { uint64_t x = s + pg * 0x9E3779B97F4A7C15ull | 1; uint64_t *q = p + pg * 512;
        for (int i = 0; i < 512; i++) { if (!(pg & 1)) { x ^= x << 13; x ^= x >> 7; x ^= x << 17; } q[i] = x; } }
}
static long verify(uint64_t *p, size_t bytes, uint64_t s) {
    long bad = 0;
    for (size_t pg = 0; pg < bytes / 4096; pg++) { uint64_t x = s + pg * 0x9E3779B97F4A7C15ull | 1; uint64_t *q = p + pg * 512;
        for (int i = 0; i < 512; i++) { if (!(pg & 1)) { x ^= x << 13; x ^= x >> 7; x ^= x << 17; } if (q[i] != x) { bad++; break; } } }
    return bad;
}
JFN(void, dropCache)(JNIEnv *e, jclass c, jint fd) { posix_fadvise(fd, 0, 0, POSIX_FADV_DONTNEED); }
#define CH (64u << 20)
static uint64_t *hog[64]; static int hogs;
JFN(void, hogFree)(JNIEnv *e, jclass c) { while (hogs) munmap(hog[--hogs], CH); }
JFN(jint, hog)(JNIEnv *e, jclass c, jint mb) {
    while (hogs < 64 && hogs * 64 < mb) { void *p = mmap(0, CH, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0); if (p == MAP_FAILED) break; fill(p, CH, hogs + 1); hog[hogs++] = p; }
    return hogs * 64;
}
JFN(jlong, hogCheck)(JNIEnv *e, jclass c) { long b = 0; for (int i = 0; i < hogs; i++) b += verify(hog[i], CH, i + 1); return b; }
JFN(jstring, ram)(JNIEnv *e, jclass c) {
    char s[200]; size_t n = 256u << 20; uint64_t *a = mmap(0, n, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (a == MAP_FAILED) return (*e)->NewStringUTF(e, "FAIL could not allocate 256 MB");
    fill(a, n, 7); long bad = verify(a, n, 7);
    double t = now(); int r = 0; do { memcpy(a, a + n / 16, n / 2); __asm__ volatile("" ::: "memory"); r++; } while (now() - t < 1000);
    snprintf(s, sizeof s, "%s256 MB pattern, %ld bad pages, copy %.1f GB/s", bad ? "FAIL " : "", bad, r * (n / 2) / 1e6 / (now() - t));
    munmap(a, n); return (*e)->NewStringUTF(e, s);
}
