// More threads than this brings no measured gain in tinyasr.
#[cfg(any(target_os = "android", target_os = "linux"))]
const MAX_THREADS: usize = 4;

// Pins the calling thread to the fastest cores and returns how many threads to use.
#[cfg(any(target_os = "android", target_os = "linux"))]
pub fn pin_to_big_cores() -> usize {
    let capacities: Vec<u32> = (0..libc::CPU_SETSIZE as usize)
        .map_while(|i| std::fs::read_to_string(format!("/sys/devices/system/cpu/cpu{i}/cpu_capacity")).ok())
        .map(|text| text.trim().parse().unwrap_or(0))
        .collect();
    let big = big_cores(&capacities);
    if big.is_empty() {
        return 1;
    }
    // SAFETY: an all-zero cpu_set_t is a valid empty set and every index is below CPU_SETSIZE.
    unsafe {
        let mut set: libc::cpu_set_t = std::mem::zeroed();
        for &core in &big {
            libc::CPU_SET(core, &mut set);
        }
        libc::sched_setaffinity(0, size_of::<libc::cpu_set_t>(), &set);
    }
    big.len().min(MAX_THREADS)
}

#[cfg(not(any(target_os = "android", target_os = "linux")))]
pub fn pin_to_big_cores() -> usize {
    1
}

#[cfg(any(test, target_os = "android", target_os = "linux"))]
fn big_cores(capacities: &[u32]) -> Vec<usize> {
    let max = capacities.iter().copied().max().unwrap_or(0);
    (0..capacities.len()).filter(|&i| max > 0 && capacities[i] * 10 >= max * 9).collect()
}

#[cfg(test)]
mod tests {
    use super::big_cores;

    #[test]
    fn picks_only_the_fastest_cluster() {
        assert_eq!(big_cores(&[300, 300, 750, 1024, 1000]), vec![3, 4]);
        assert_eq!(big_cores(&[0, 0]), Vec::<usize>::new());
        assert_eq!(big_cores(&[]), Vec::<usize>::new());
    }
}
