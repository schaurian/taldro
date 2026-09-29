//! A minimal IPP/1.1 codec (RFC 8010) for the five operations the agent uses (plan, decided
//! question 18). Collections and ranges are decoded; everything else is kept as bytes.

pub mod op {
    pub const PRINT_JOB: u16 = 0x0002;
    pub const CANCEL_JOB: u16 = 0x0008;
    pub const GET_JOB_ATTRIBUTES: u16 = 0x0009;
    pub const GET_JOBS: u16 = 0x000A;
    pub const GET_PRINTER_ATTRIBUTES: u16 = 0x000B;
    pub const CUPS_GET_PRINTERS: u16 = 0x4002;
}

pub mod tag {
    pub const OPERATION: u8 = 0x01;
    pub const JOB: u8 = 0x02;
    pub const END: u8 = 0x03;
    pub const PRINTER: u8 = 0x04;
    pub const INTEGER: u8 = 0x21;
    pub const BOOLEAN: u8 = 0x22;
    pub const ENUM: u8 = 0x23;
    pub const RANGE: u8 = 0x33;
    pub const BEG_COLLECTION: u8 = 0x34;
    pub const END_COLLECTION: u8 = 0x37;
    pub const TEXT: u8 = 0x41;
    pub const NAME: u8 = 0x42;
    pub const KEYWORD: u8 = 0x44;
    pub const URI: u8 = 0x45;
    pub const CHARSET: u8 = 0x47;
    pub const LANGUAGE: u8 = 0x48;
    pub const MIME: u8 = 0x49;
    pub const MEMBER_NAME: u8 = 0x4A;
}

#[derive(Debug, Clone, PartialEq)]
pub enum Value {
    Integer(i32),
    Boolean(bool),
    Enum(i32),
    Range(i32, i32),
    /// text, name, keyword, uri, charset, language, mime type
    Text(String),
    Collection(Vec<(String, Value)>),
    Other(u8, Vec<u8>),
}

impl Value {
    pub fn text(&self) -> Option<&str> {
        if let Value::Text(s) = self {
            Some(s)
        } else {
            None
        }
    }

    pub fn int(&self) -> Option<i32> {
        match self {
            Value::Integer(v) | Value::Enum(v) => Some(*v),
            _ => None,
        }
    }
}

type Attrs = Vec<(u8, String, Vec<Vec<u8>>)>;

pub struct Request {
    op: u16,
    id: u32,
    operation: Attrs,
    job: Attrs,
}

impl Request {
    /// With the attributes every request starts with, and `requesting-user-name`.
    pub fn new(op: u16, id: u32, printer_uri: &str) -> Request {
        Request {
            op,
            id,
            operation: Vec::new(),
            job: Vec::new(),
        }
        .op(tag::CHARSET, "attributes-charset", "utf-8")
        .op(tag::LANGUAGE, "attributes-natural-language", "en")
        .op(tag::URI, "printer-uri", printer_uri)
        .op(tag::NAME, "requesting-user-name", "taldro-print")
    }

    pub fn op(mut self, tag: u8, name: &str, value: &str) -> Request {
        self.operation
            .push((tag, name.to_owned(), vec![value.as_bytes().to_vec()]));
        self
    }

    pub fn op_int(mut self, tag: u8, name: &str, value: i32) -> Request {
        self.operation
            .push((tag, name.to_owned(), vec![value.to_be_bytes().to_vec()]));
        self
    }

    pub fn op_many(mut self, tag: u8, name: &str, values: &[&str]) -> Request {
        self.operation.push((
            tag,
            name.to_owned(),
            values.iter().map(|v| v.as_bytes().to_vec()).collect(),
        ));
        self
    }

    pub fn job(mut self, tag: u8, name: &str, value: &str) -> Request {
        self.job
            .push((tag, name.to_owned(), vec![value.as_bytes().to_vec()]));
        self
    }

    pub fn encode(&self, document: &[u8]) -> Vec<u8> {
        fn group(out: &mut Vec<u8>, delimiter: u8, attrs: &Attrs) {
            out.push(delimiter);
            for (tag, name, values) in attrs {
                for (i, v) in values.iter().enumerate() {
                    let n = if i == 0 { name.as_bytes() } else { &[] };
                    out.push(*tag);
                    out.extend_from_slice(&(n.len() as u16).to_be_bytes());
                    out.extend_from_slice(n);
                    out.extend_from_slice(&(v.len() as u16).to_be_bytes());
                    out.extend_from_slice(v);
                }
            }
        }
        let mut out = vec![1, 1];
        out.extend_from_slice(&self.op.to_be_bytes());
        out.extend_from_slice(&self.id.to_be_bytes());
        group(&mut out, tag::OPERATION, &self.operation);
        if !self.job.is_empty() {
            group(&mut out, tag::JOB, &self.job);
        }
        out.push(tag::END);
        out.extend_from_slice(document);
        out
    }
}

pub type Group = Vec<(String, Vec<Value>)>;

#[derive(Debug, Clone, PartialEq)]
pub struct Response {
    pub status: u16,
    pub id: u32,
    pub groups: Vec<(u8, Group)>,
}

impl Response {
    pub fn first(&self, group: u8) -> Option<&Group> {
        self.all(group).next()
    }

    pub fn all(&self, group: u8) -> impl Iterator<Item = &Group> {
        self.groups
            .iter()
            .filter(move |(g, _)| *g == group)
            .map(|(_, a)| a)
    }
}

/// The values of `name`, or none.
pub fn get<'a>(attrs: &'a [(String, Vec<Value>)], name: &str) -> &'a [Value] {
    attrs
        .iter()
        .find(|(n, _)| n == name)
        .map_or(&[], |(_, v)| v.as_slice())
}

#[derive(Debug, thiserror::Error)]
#[error("not an IPP response")]
pub struct DecodeError;

struct Reader<'a> {
    b: &'a [u8],
    at: usize,
}

impl Reader<'_> {
    fn take(&mut self, n: usize) -> Result<&[u8], DecodeError> {
        let s = self.b.get(self.at..self.at + n).ok_or(DecodeError)?;
        self.at += n;
        Ok(s)
    }
    fn u8(&mut self) -> Result<u8, DecodeError> {
        Ok(self.take(1)?[0])
    }
    fn u16(&mut self) -> Result<u16, DecodeError> {
        let s = self.take(2)?;
        Ok(u16::from_be_bytes([s[0], s[1]]))
    }
    /// One `name-length name value-length value` after its tag.
    fn nv(&mut self) -> Result<(String, Vec<u8>), DecodeError> {
        let n = self.u16()? as usize;
        let name = String::from_utf8_lossy(self.take(n)?).into_owned();
        let v = self.u16()? as usize;
        Ok((name, self.take(v)?.to_vec()))
    }
}

fn scalar(tag: u8, v: Vec<u8>) -> Value {
    let int = |v: &[u8]| {
        v.get(..4)
            .map(|b| i32::from_be_bytes([b[0], b[1], b[2], b[3]]))
    };
    match tag {
        tag::INTEGER => int(&v).map_or(Value::Other(tag, v.clone()), Value::Integer),
        tag::ENUM => int(&v).map_or(Value::Other(tag, v.clone()), Value::Enum),
        tag::BOOLEAN => Value::Boolean(v.first() == Some(&1)),
        tag::RANGE if v.len() == 8 => {
            Value::Range(int(&v[..4]).unwrap_or(0), int(&v[4..]).unwrap_or(0))
        }
        tag::TEXT
        | tag::NAME
        | tag::KEYWORD
        | tag::URI
        | tag::CHARSET
        | tag::LANGUAGE
        | tag::MIME => Value::Text(String::from_utf8_lossy(&v).into_owned()),
        _ => Value::Other(tag, v),
    }
}

/// The members of a collection whose `begCollection` was just read, up to its `endCollection`.
fn collection(r: &mut Reader<'_>) -> Result<Value, DecodeError> {
    let mut members: Vec<(String, Value)> = Vec::new();
    let mut current: Option<String> = None;
    loop {
        let t = r.u8()?;
        let (_, v) = r.nv()?;
        match t {
            tag::END_COLLECTION => return Ok(Value::Collection(members)),
            tag::MEMBER_NAME => current = Some(String::from_utf8_lossy(&v).into_owned()),
            tag::BEG_COLLECTION => {
                let inner = collection(r)?;
                members.push((current.clone().unwrap_or_default(), inner));
            }
            _ => members.push((current.clone().unwrap_or_default(), scalar(t, v))),
        }
    }
}

pub fn decode(bytes: &[u8]) -> Result<Response, DecodeError> {
    let mut r = Reader { b: bytes, at: 0 };
    r.take(2)?;
    let status = r.u16()?;
    let id = u32::from_be_bytes(r.take(4)?.try_into().map_err(|_| DecodeError)?);
    let mut groups: Vec<(u8, Group)> = Vec::new();
    loop {
        let t = r.u8()?;
        if t == tag::END {
            break;
        }
        if t < 0x10 {
            groups.push((t, Vec::new()));
            continue;
        }
        let (name, v) = r.nv()?;
        let value = if t == tag::BEG_COLLECTION {
            collection(&mut r)?
        } else {
            scalar(t, v)
        };
        let (_, attrs) = groups.last_mut().ok_or(DecodeError)?;
        if name.is_empty() {
            // An additional value of the attribute before it.
            attrs.last_mut().ok_or(DecodeError)?.1.push(value);
        } else {
            attrs.push((name, vec![value]));
        }
    }
    Ok(Response { status, id, groups })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn attr(tag: u8, name: &str, value: &[u8]) -> Vec<u8> {
        let mut b = vec![tag];
        b.extend_from_slice(&(name.len() as u16).to_be_bytes());
        b.extend_from_slice(name.as_bytes());
        b.extend_from_slice(&(value.len() as u16).to_be_bytes());
        b.extend_from_slice(value);
        b
    }

    /// Mutation (MT7): the `name.is_empty()` arm starting a new, nameless attribute -> the second
    /// keyword is lost from `printer-state-reasons` and the assertion fails.
    #[test]
    fn a_multi_valued_attribute_keeps_every_value() {
        let mut b = vec![1, 1, 0, 0, 0, 0, 0, 7, tag::PRINTER];
        b.extend(attr(
            tag::KEYWORD,
            "printer-state-reasons",
            b"media-empty-error",
        ));
        b.extend(attr(tag::KEYWORD, "", b"cover-open-report"));
        b.extend(attr(tag::ENUM, "printer-state", &5i32.to_be_bytes()));
        b.push(tag::END);
        let r = decode(&b).unwrap();
        assert_eq!(r.id, 7);
        let printer = r.first(tag::PRINTER).unwrap();
        assert_eq!(
            get(printer, "printer-state-reasons"),
            [
                Value::Text("media-empty-error".into()),
                Value::Text("cover-open-report".into())
            ]
        );
        assert_eq!(get(printer, "printer-state"), [Value::Enum(5)]);
    }

    #[test]
    fn a_collection_and_a_range_decode() {
        let mut b = vec![1, 1, 0, 0, 0, 0, 0, 1, tag::PRINTER];
        b.extend(attr(tag::BEG_COLLECTION, "media-col-ready", b""));
        b.extend(attr(tag::MEMBER_NAME, "", b"media-size"));
        b.extend(attr(tag::BEG_COLLECTION, "", b""));
        b.extend(attr(tag::MEMBER_NAME, "", b"x-dimension"));
        b.extend(attr(tag::INTEGER, "", &6200i32.to_be_bytes()));
        b.extend(attr(tag::MEMBER_NAME, "", b"y-dimension"));
        let mut range = 0i32.to_be_bytes().to_vec();
        range.extend(100_000i32.to_be_bytes());
        b.extend(attr(tag::RANGE, "", &range));
        b.extend(attr(tag::END_COLLECTION, "", b""));
        b.extend(attr(tag::END_COLLECTION, "", b""));
        b.push(tag::END);
        let r = decode(&b).unwrap();
        let col = &get(r.first(tag::PRINTER).unwrap(), "media-col-ready")[0];
        let Value::Collection(members) = col else {
            panic!("{col:?}")
        };
        let Value::Collection(size) = &members[0].1 else {
            panic!("{members:?}")
        };
        assert_eq!(size[0], ("x-dimension".into(), Value::Integer(6200)));
        assert_eq!(size[1], ("y-dimension".into(), Value::Range(0, 100_000)));
    }

    #[test]
    fn a_request_encodes_its_groups_in_order() {
        let body = Request::new(op::PRINT_JOB, 3, "ipp://localhost/printers/ok")
            .op(tag::NAME, "job-name", "taldro-x")
            .op_many(
                tag::KEYWORD,
                "requested-attributes",
                &["job-id", "job-state"],
            )
            .job(tag::KEYWORD, "media", "Custom.62x26mm")
            .encode(b"%PDF");
        assert_eq!(&body[..8], &[1, 1, 0, 2, 0, 0, 0, 3]);
        assert_eq!(body[8], tag::OPERATION);
        assert!(body.ends_with(&[tag::END, b'%', b'P', b'D', b'F']));
        // The job group's delimiter followed by its one attribute, `media`: a bare 0x02 would also
        // match the operation code and length bytes.
        let job_group = body
            .windows(9)
            .position(|w| w == [tag::JOB, tag::KEYWORD, 0, 5, b'm', b'e', b'd', b'i', b'a'])
            .unwrap();
        let requested = body
            .windows(20)
            .position(|w| w == b"requested-attributes")
            .unwrap();
        assert!(requested < job_group, "operation attributes come first");
        // The second value of a multi-valued attribute has an empty name.
        let second = body.windows(13).position(|w| {
            w == [
                tag::KEYWORD,
                0,
                0,
                0,
                9,
                b'j',
                b'o',
                b'b',
                b'-',
                b's',
                b't',
                b'a',
                b't',
            ]
        });
        assert!(
            second.is_some(),
            "job-state follows job-id as an additional value"
        );
    }

    #[test]
    fn a_truncated_response_is_an_error() {
        assert!(decode(&[1, 1, 0]).is_err());
        assert!(decode(&[1, 1, 0, 0, 0, 0, 0, 1, tag::PRINTER, tag::KEYWORD, 0, 9]).is_err());
    }
}
