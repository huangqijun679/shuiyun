//! LRC 歌词解析

pub struct Line {
    pub ms: u64,
    pub text: String,
}

pub fn parse(src: &str) -> Vec<Line> {
    let mut out = Vec::new();
    for raw in src.lines() {
        let mut rest = raw.trim();
        let mut stamps = Vec::new();
        while let Some(body) = rest.strip_prefix('[') {
            let Some((tag, after)) = body.split_once(']') else { break };
            match parse_stamp(tag) {
                Some(ms) => stamps.push(ms),
                None => break, // [ti:] [ar:] 等元信息
            }
            rest = after;
        }
        let text = rest.trim();
        for ms in stamps {
            out.push(Line { ms, text: text.to_string() });
        }
    }
    out.sort_by_key(|l| l.ms);
    out.retain(|l| !l.text.is_empty());
    out
}

fn parse_stamp(tag: &str) -> Option<u64> {
    let (m, s) = tag.split_once(':')?;
    let m: u64 = m.parse().ok()?;
    let s: f64 = s.parse().ok()?;
    Some(m * 60_000 + (s * 1000.0) as u64)
}

/// 当前时间对应的行号
pub fn index_at(lines: &[Line], ms: u64) -> Option<usize> {
    lines.partition_point(|l| l.ms <= ms).checked_sub(1)
}

#[cfg(test)]
mod tests {
    #[test]
    fn basic() {
        let l = super::parse("[ti:x]\n[00:01.50]a\n[00:00.50][00:03.00]b\n");
        assert_eq!(l.len(), 3);
        assert_eq!(l[0].text, "b");
        assert_eq!(super::index_at(&l, 1600), Some(1));
        assert_eq!(super::index_at(&l, 100), None);
    }
}
