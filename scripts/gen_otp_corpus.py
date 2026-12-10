#!/usr/bin/env python3
"""Generate the labelled OTP corpus used by OtpDetectorCorpusTest.

All samples are synthetic: codes, amounts, masks and names are random or made up; no real
messages or personal data. Deterministic (fixed seed), so re-running gives the same file.

    python scripts/gen_otp_corpus.py  ->  app/src/test/resources/otp/otp_corpus.json

Each sample: id, category, sender, source ("SMS" or an app package name), body, and the labels
code (null for negatives), issuer, purpose, validity (minutes), amount, merchant. A label left
out (None) is not checked by the test.
"""
import json
import os
import random

rng = random.Random(20261210)
SAMPLES = []


def code(n=6, alnum=False, lead_zero_ok=True):
    if alnum:
        chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        while True:
            c = "".join(rng.choice(chars) for _ in range(n))
            if any(ch.isdigit() for ch in c) and any(ch.isalpha() for ch in c):
                return c
    first = rng.choice("0123456789" if lead_zero_ok else "123456789")
    return first + "".join(rng.choice("0123456789") for _ in range(n - 1))


def last4():
    return "".join(rng.choice("0123456789") for _ in range(4))


def amount():
    v = rng.choice([149, 299, 499, 999, 1250, 2499, 3999, 5600, 12000, 45999, 875, 64, 18500])
    paise = rng.choice(["", ".00", ".50", ".99"])
    return v, paise


def fmt_inr(v, paise=""):
    s = str(v)
    if v >= 1000:
        s = f"{v:,}"
    return s + paise


def mobile():
    return rng.choice("6789") + "".join(rng.choice("0123456789") for _ in range(9))


def date():
    return f"{rng.randint(1, 28):02d}-{rng.randint(1, 12):02d}-{rng.choice(['24', '25', '2025', '2026'])}"


def ref(n=12):
    return "".join(rng.choice("0123456789") for _ in range(n))


def add(category, sender, body, code=None, issuer=None, purpose=None, validity=None, amount=None, merchant=None, source="SMS"):
    SAMPLES.append({
        "id": f"{category}-{len([s for s in SAMPLES if s['category'] == category]) + 1:03d}",
        "category": category,
        "sender": sender,
        "source": source,
        "body": body,
        "code": code,
        "issuer": issuer,
        "purpose": purpose,
        "validity": validity,
        "amount": amount,
        "merchant": merchant,
    })


# --------------------------------------------------------------------------- banks

BANKS = [
    ("VM-HDFCBK-S", "HDFC Bank", "HDFC Bank"),
    ("AD-ICICIT-S", "ICICI Bank", "ICICI Bank"),
    ("JM-SBIOTP-S", "SBI", "SBI"),
    ("VK-AXISBK-S", "Axis Bank", "Axis Bank"),
    ("BZ-KOTAKB-S", "Kotak Bank", "Kotak Mahindra Bank"),
    ("VM-PNBSMS-S", "PNB", "Punjab National Bank"),
    ("AX-BOBOTP-S", "Bank of Baroda", "Bank of Baroda"),
    ("JD-CANBNK-S", "Canara Bank", "Canara Bank"),
    ("VM-IDFCFB-S", "IDFC FIRST Bank", "IDFC FIRST Bank"),
    ("AD-INDUSB-S", "IndusInd Bank", "IndusInd Bank"),
    ("VK-YESBNK-S", "Yes Bank", "Yes Bank"),
    ("JM-FEDBNK-S", "Federal Bank", "Federal Bank"),
    ("VM-UNIONB-S", "Union Bank", "Union Bank of India"),
    ("AD-SBICRD-S", "SBI Card", "SBI Card"),
    ("VM-AUBANK-S", "AU Bank", "AU Small Finance Bank"),
    ("BP-RBLBNK-S", "RBL Bank", "RBL Bank"),
]
MERCHANTS = ["AMAZON", "FLIPKART", "SWIGGY", "ZOMATO LTD", "MakeMyTrip", "BOOKMYSHOW", "Myntra", "Apple Services",
             "NETFLIX.COM", "IRCTC", "Reliance Digital", "BigBasket", "Uber India", "Nykaa", "Croma Retail"]

bank_login = [
    ("{c} is your OTP for login to {b} NetBanking. Valid for {v} mins. Do not share it with anyone. -{b}", "LOGIN"),
    ("Dear Customer, OTP for login to {b} Internet Banking is {c}. It is valid for {v} minutes. Never share your OTP with anyone.", "LOGIN"),
    ("OTP is {c} for logging in to {b} mobile banking app. OTP valid for {v} min. Do not share OTP with anyone including bank staff.", "LOGIN"),
    ("Your one time password for {b} net banking login is {c}. Please do not disclose it to anyone. Valid for {v} minutes.", "LOGIN"),
]
bank_txn = [
    ("{c} is OTP for txn of INR {a} at {m} on {b} card ending {l}. Valid till {t}. Do not share OTP for security reasons.", None),
    ("OTP for transaction of Rs. {a} at {m} using {b} Credit Card XX{l} is {c}. Valid for {v} mins. Never share OTP.", "v"),
    ("Dear Customer, {c} is the One Time Password (OTP) for your online purchase of Rs {a} at {m} with your {b} Debit Card ending {l}. Valid for {v} minutes. Do not share.", "v"),
    ("Use OTP {c} to authorize payment of Rs {a} to {m} via {b} card XX{l}. OTP valid for {v} min. If not initiated by you, call 1800{tf}.", "v"),
    ("OTP {c} for purchase of INR {a} at {m} on your {b} card no. XX{l}. Don't share with anyone. Valid for {v} mins.", "v"),
    ("Your OTP to approve e-mandate of Rs {a} towards {m} on {b} A/c XX{l} is {c}. Valid {v} mins. Bank never asks for OTP.", "v"),
]
bank_other = [
    ("OTP to add beneficiary {name} to your {b} A/c XX{l} is {c}. Valid for {v} mins. Do not share with anyone. Call 1800{tf} if not you.", "TRANSACTION"),
    ("{c} is the OTP to reset your {b} NetBanking password. Valid for {v} minutes. Do NOT share this OTP with anyone.", "PASSWORD_RESET"),
    ("OTP for generating your {b} Debit Card PIN for card ending {l} is {c}. Valid for {v} mins. Never share it.", "PASSWORD_RESET"),
    ("Your OTP for registering {b} mobile banking on new device is {c}. Valid for {v} min. If not requested, call 1800{tf}.", "SIGN_UP"),
    ("Dear Customer, {c} is your OTP to set UPI PIN for {b} A/c XX{l}. Do not share OTP with anyone. -{b}", "PASSWORD_RESET"),
]

for sender, bname, issuer in BANKS:
    tpl, purpose = rng.choice(bank_login)
    v = rng.choice([3, 5, 10])
    c = code()
    add("bank", sender, tpl.format(c=c, b=bname, v=v), c, issuer, purpose, v if "{v}" in tpl else None)

    for _ in range(2):
        tpl, has_v = rng.choice(bank_txn)
        a, p = amount()
        m = rng.choice(MERCHANTS)
        v = rng.choice([3, 5, 10])
        c = code()
        t = f"{rng.randint(10, 23)}:{rng.randint(10, 59)}"
        body = tpl.format(c=c, b=bname, a=fmt_inr(a, p), m=m, l=last4(), v=v, t=t, tf=ref(7))
        add("bank", sender, body, c, issuer, "TRANSACTION", v if has_v else None, float(a) + (float(p) if p else 0.0), m)

    tpl, purpose = rng.choice(bank_other)
    v = rng.choice([5, 10, 15])
    c = code()
    body = tpl.format(c=c, b=bname, l=last4(), v=v, tf=ref(7), name=rng.choice(["RAHUL K", "PRIYA S", "AMIT VERMA", "SNEHA R"]))
    add("bank", sender, body, c, issuer, purpose, v if "{v}" in tpl else None)

# Some banks send 8-digit and split codes.
c = code(8)
add("bank", "VM-HDFCBK-S", f"Your OTP for HDFC Bank NetBanking is {c}. Valid for 5 mins. Do not share it with anyone.", c, "HDFC Bank", "LOGIN", 5)
c = code(6)
add("bank", "AD-ICICIT-S", f"OTP: {c[:3]} {c[3:]} for ICICI Bank iMobile login. Valid 5 mins. Never share.", c, "ICICI Bank", "LOGIN", 5)
c = code(6)
add("bank", "VK-AXISBK-S", f"Axis Bank: Your OTP is {c[:3]}-{c[3:]}. Valid for 3 minutes. Do not share with anyone.", c, "Axis Bank", None, 3)
c = code(4)
add("bank", "JD-CANBNK-S", f"{c} is your OTP for Canara ai1 login. Valid 2 mins. Canara Bank never asks for OTP.", c, "Canara Bank", "LOGIN", 2)
c = code(7)
add("bank", "JM-SBIOTP-S", f"OTP for YONO SBI login is {c}. Valid for 10 mins. Do not share it with anyone.", c, "SBI", "LOGIN", 10)
c = code(6)
add("bank", "VM-HDFCBK-S", f"Dear Customer, OTP is {c} for HDFC Bank credit card XX{last4()} limit enhancement request dated {date()}. OTP valid for 15 mins.", c, "HDFC Bank", None, 15)

# --------------------------------------------------------------------------- Hindi / Hinglish

hindi = [
    ("VM-SBIOTP-S", "SBI", "आपका SBI OTP {c} है। यह {v} मिनट के लिए मान्य है। इसे किसी के साथ साझा न करें।", "SBI", None),
    ("AD-HDFCBK-S", "HDFC Bank", "{c} आपका HDFC Bank OTP है। इसे किसी के साथ साझा न करें। {v} मिनट के लिए मान्य।", "HDFC Bank", None),
    ("JD-PAYTMB-S", "Paytm", "Aapka Paytm OTP {c} hai. Ye {v} min tak valid hai. Kisi ke saath share na karein.", "Paytm", None),
    ("VK-PHONPE-S", "PhonePe", "PhonePe login ke liye aapka OTP {c} hai. Kisi ko na batayein. {v} min tak valid.", "PhonePe", "LOGIN"),
    ("AX-UIDAI-S", "UIDAI", "आधार प्रमाणीकरण के लिए आपका ओटीपी {c} है। यह {v} मिनट के लिए वैध है। -UIDAI", "UIDAI (Aadhaar)", None),
    ("VM-ICICIT-S", "ICICI", "प्रिय ग्राहक, आपका वन टाइम पासवर्ड (OTP) {c} है। कृपया इसे किसी के साथ साझा न करें। -ICICI Bank", "ICICI Bank", None),
    ("BZ-AMAZON-S", "Amazon", "Amazon par login karne ke liye OTP {c} hai. Ise kisi ke saath share na karein.", "Amazon", "LOGIN"),
    ("JM-FLPKRT-S", "Flipkart", "Flipkart: aapka verification code {c} hai. {v} min ke liye valid. Kisi ke saath share na karein.", "Flipkart", None),
    ("VM-IRCTCI-S", "IRCTC", "IRCTC: आपका OTP {c} है। टिकट बुकिंग पूरी करने के लिए इसका उपयोग करें।", "IRCTC", None),
    ("AD-AXISBK-S", "Axis Bank", "Axis Bank: Rs {a} ke transaction ke liye OTP {c} hai. Kisi ke saath share na karein.", "Axis Bank", "TRANSACTION"),
    ("VK-KOTAKB-S", "Kotak", "आपका Kotak OTP है: {c}। {v} मिनट में समाप्त होगा। किसी को न बताएं।", "Kotak Mahindra Bank", None),
    ("JD-SWIGGY-S", "Swiggy", "{c} aapka Swiggy OTP hai. Delivery partner ko order lene par hi batayein.", "Swiggy", "DELIVERY"),
]
for sender, _, tpl, issuer, purpose in hindi:
    for devanagari in (False, True):
        c = code(rng.choice([4, 6, 6]))
        v = rng.choice([5, 10])
        a, p = amount()
        body = tpl.format(c=c, v=v, a=fmt_inr(a))
        if devanagari and "है" in tpl:
            body = body.replace(c, c.translate(str.maketrans("0123456789", "०१२३४५६७८९")), 1)
        validity = v if ("{v} मिनट के लिए" in tpl or "{v} min" in tpl or "{v} मिनट" in tpl) else None
        if "{v} मिनट में समाप्त" in tpl:
            validity = None
        if "वैध है" in tpl:
            validity = v
        add("hindi", sender, body, c, issuer, purpose, validity)

# --------------------------------------------------------------------------- UPI & wallets

upi = [
    ("VM-PHONPE-S", "{c} is your PhonePe verification code. Do not share this code with anyone. PhonePe never asks for OTP. {h}", "PhonePe", "VERIFICATION"),
    ("JD-PAYTMB-S", "{c} is your Paytm Login OTP. Valid for {v} mins. Do not share it with anyone. -Paytm", "Paytm", "LOGIN"),
    ("AD-GPAYIN-S", "Your Google Pay verification code is {c}. Don't share this code with anyone.", "Google Pay", "VERIFICATION"),
    ("VK-BHIMUP-S", "Dear User, {c} is your OTP for BHIM UPI registration. Valid for {v} minutes. Never share.", "BHIM", "SIGN_UP"),
    ("BZ-MOBIKW-S", "{c} is the OTP for your MobiKwik wallet payment of Rs {a} to {m}. Valid for {v} mins.", "MobiKwik", "TRANSACTION"),
    ("VM-AMZPAY-S", "Amazon Pay: OTP to add Rs {a} to your Amazon Pay balance is {c}. Do not share.", "Amazon Pay", "TRANSACTION"),
    ("JM-FRCHRG-S", "Freecharge OTP: {c}. Use this to log in. Valid for {v} min. Do not share.", "Freecharge", "LOGIN"),
    ("AX-CREDIN-S", "{c} is your CRED login OTP. this code is valid for {v} minutes. do not share it with anyone.", "CRED", "LOGIN"),
    ("VM-AIRBNK-S", "OTP for Airtel Payments Bank transaction of Rs {a} is {c}. Valid {v} mins. Do not share with anyone.", "Airtel Payments Bank", "TRANSACTION"),
    ("JD-PAYTMB-S", "Use {c} as OTP to pay Rs {a} at {m} using Paytm Postpaid. Never share OTP. -Paytm", "Paytm", "TRANSACTION"),
    ("AD-SLICEI-S", "{c} is your slice OTP to verify your mobile number. Do not share. -slice", "Slice", "SIGN_UP"),
    ("VK-PHONPE-S", "PhonePe: OTP to link your bank account is {c}. It is valid for {v} minutes. Do not share.", "PhonePe", "VERIFICATION"),
]
for sender, tpl, issuer, purpose in upi:
    for _ in range(2):
        c = code(rng.choice([6, 6, 4]))
        v = rng.choice([5, 10])
        a, p = amount()
        m = rng.choice(["SWIGGY", "Zomato", "Big Bazaar", "Reliance Fresh"])
        body = tpl.format(c=c, v=v, a=fmt_inr(a), m=m, h=rng.choice(["", "Ab+9xK2LqWe", "FA+9qCX9VSu"]))
        amt = float(a) if "{a}" in tpl else None
        mer = m if "{m}" in tpl else None
        add("upi", sender, body.strip(), c, issuer, purpose, v if "{v}" in tpl else None, amt if purpose == "TRANSACTION" else None, mer)

# --------------------------------------------------------------------------- e-commerce, food, travel, apps

ecom = [
    ("VM-AMAZON-S", "{c} is your Amazon OTP. Do not share it with anyone.", "Amazon", None),
    ("JD-AMAZON-S", "Your Amazon OTP for delivery of order #{o} is {c}. Share it with the delivery agent only after you receive the package.", "Amazon", "DELIVERY"),
    ("AD-FLPKRT-S", "{c} is the OTP for your Flipkart account. Valid for {v} minutes. Do not share this with anyone.", "Flipkart", None),
    ("VK-FLPKRT-S", "Your Flipkart delivery OTP is {c}. Share this with our Wishmaster only when your order {fo} is delivered.", "Flipkart", "DELIVERY"),
    ("BZ-MYNTRA-S", "{c} is your Myntra verification code. Valid for {v} minutes.", "Myntra", None),
    ("JM-MEESHO-S", "Your Meesho login OTP is {c}. Do not share it with anyone. Code valid for {v} mins.", "Meesho", "LOGIN"),
    ("VM-SWIGGY-S", "{c} is your OTP to log in to Swiggy. Please do not share it with anyone.", "Swiggy", "LOGIN"),
    ("AD-ZOMATO-S", "Your Zomato verification code is {c}. Do not share this code with anyone.", "Zomato", None),
    ("JD-ZEPTON-S", "{c} is your OTP for Zepto. Do not share with anyone.", "Zepto", None),
    ("VK-BLNKIT-S", "Blinkit: Share OTP {c} with delivery partner to receive your order.", "Blinkit", "DELIVERY"),
    ("BZ-BIGBKT-S", "{c} is your bigbasket OTP. Please do not share it with anyone.", "BigBasket", None),
    ("JM-UBERIN-S", "Your Uber code is {c}. Never share this code.", "Uber", None),
    ("VM-OLACAB-S", "Your OTP for Ola ride is {c4}. Share with the driver to start your trip.", "Ola", None),
    ("AD-RAPIDO-S", "{c4} is your Rapido ride OTP. Share it with the captain at pickup.", "Rapido", "DELIVERY"),
    ("JD-IRCTCI-S", "{c} is the OTP for your IRCTC registration. Valid for {v} minutes. Do not share.", "IRCTC", "SIGN_UP"),
    ("VK-MMTRIP-S", "Use {c} to login to your MakeMyTrip account. OTP is valid for {v} minutes.", "MakeMyTrip", "LOGIN"),
    ("BZ-ZERODH-S", "{c} is your Kite login OTP. Valid for {v} mins. Do not share with anyone - Zerodha", "Zerodha", "LOGIN"),
    ("JM-GROWWS-S", "Your Groww OTP is {c}. Don't share it with anyone. Valid for {v} minutes.", "Groww", None),
    ("VM-NYKAAC-S", "Nykaa: {c} is your one time password to sign up. Valid for {v} mins.", "Nykaa", "SIGN_UP"),
    ("AD-TATNEU-S", "Dear customer, {c} is the OTP to login to Tata Neu. Valid for {v} minutes. Do not share.", "Tata Neu", "LOGIN"),
    ("JD-DREAMX-S", "{c} is your Dream11 OTP to verify your mobile number.", "Dream11", "SIGN_UP"),
    ("VK-JIOINF-S", "{c} is your OTP for Jio login. This OTP is valid for {v} minutes. Never share.", "Jio", "LOGIN"),
    ("BZ-AIRTEL-S", "Your Airtel Thanks App OTP is {c}. Do not share with anyone. Valid for {v} min.", "Airtel", None),
    ("JM-LICIND-S", "OTP for LIC customer portal registration is {c}. Valid for {v} minutes.", "LIC", "SIGN_UP"),
    ("VM-AJIOIN-S", "Your AJIO OTP to complete Cash on Delivery order of Rs {a} is {c}.", "AJIO", "DELIVERY"),
]
for sender, tpl, issuer, purpose in ecom:
    for _ in range(2):
        c = code(6)
        c4 = code(4)
        v = rng.choice([5, 10, 15])
        a, p = amount()
        body = tpl.format(c=c, c4=c4, v=v, a=fmt_inr(a), o=f"{rng.randint(401, 408)}-{ref(7)}-{ref(7)}", fo=f"OD{ref(18)}")
        add("ecom", sender, body, c4 if "{c4}" in tpl else c, issuer, purpose, v if "{v}" in tpl else None)

# --------------------------------------------------------------------------- government

gov = [
    ("AX-UIDAI-S", "{c} is the OTP for Aadhaar (XX{l}) for eKYC. Valid for {v} min. Do not share OTP with anyone. -UIDAI", "UIDAI (Aadhaar)", "VERIFICATION"),
    ("VM-UIDAI-S", "OTP for Aadhaar XX{l} is {c} (valid for {v} mins) to update mobile number. -UIDAI", "UIDAI (Aadhaar)", "VERIFICATION"),
    ("JD-DGLOCK-S", "{c} is your OTP to sign in to DigiLocker. Valid for {v} minutes. Do not share.", "DigiLocker", "LOGIN"),
    ("VK-DGLOCK-S", "Your DigiLocker verification code is {c}. Valid for {v} minutes.", "DigiLocker", "VERIFICATION"),
    ("AD-ITDEFL-S", "Dear Taxpayer, OTP for e-Filing login is {c}. Valid for {v} minutes. Do not share. -Income Tax Department", "Income Tax Department", "LOGIN"),
    ("BZ-ITDEFL-S", "OTP for e-verification of ITR for AY {ay} is {c}. Valid for {v} mins. -Income Tax Department", "Income Tax Department", "VERIFICATION"),
    ("JM-EPFOHO-S", "{c} is your OTP for UAN {uan} activation. Please do not share it with anyone. -EPFO", "EPFO", "SIGN_UP"),
    ("VM-UMANGG-S", "Your UMANG OTP is {c}. Valid for {v} minutes. Do not share it with anyone.", "UMANG", None),
    ("AD-NHCWIN-S", "Your OTP to register/access CoWIN is {c}. It will be valid for 3 minutes. - CoWIN", "CoWIN", "SIGN_UP"),
    ("JD-VAHAAN-S", "OTP for Parivahan Sewa service for application no {app} is {c}. Valid for {v} mins.", "Parivahan", None),
    ("VK-PSPSEV-S", "{c} is the OTP for your Passport Seva login. Valid for {v} minutes.", "Passport Seva", "LOGIN"),
    ("BZ-GSTIND-S", "OTP for GST registration is {c}. Valid for {v} minutes. -GSTN", "GSTN", "SIGN_UP"),
    ("JM-ABHAID-S", "Your OTP for ABHA verification is {c}. Valid for {v} minutes. Do not share.", "ABHA", "VERIFICATION"),
    ("VM-NSDLCR-S", "OTP for NPS transaction of Rs {a} is {c}. Valid for {v} minutes. Do not share. -NSDL", "NSDL", "TRANSACTION"),
]
for sender, tpl, issuer, purpose in gov:
    for _ in range(2):
        c = code(6)
        v = rng.choice([10, 15, 30])
        a, p = amount()
        body = tpl.format(c=c, v=v, l=last4(), ay="2025-26", uan=ref(12), app=f"{rng.randint(10, 99)}{ref(8)}", a=fmt_inr(a))
        validity = 3 if "valid for 3 minutes" in tpl else (v if "{v}" in tpl else None)
        add("gov", sender, body, c, issuer, purpose, validity, float(a) if purpose == "TRANSACTION" else None)

# --------------------------------------------------------------------------- international (SMS from numbers, and app notifications)

intl = [
    ("+12025550143", "G-{c} is your Google verification code.", "Google", "VERIFICATION", "SMS"),
    ("22000", "Your Microsoft account security code is {c}.", "Microsoft", None, "SMS"),
    ("+447700900123", "Your Apple ID Code is: {c}. Don't share it with anyone.", "Apple", None, "SMS"),
    ("32665", "{c} is your Facebook confirmation code", "Facebook", "VERIFICATION", "SMS"),
    ("+12025550199", "{c} is your Instagram code. Don't share it.", "Instagram", None, "SMS"),
    ("+14155550123", "Your WhatsApp code: {c3}\nYou can also tap on this link to verify your phone: v.whatsapp.com/{c}\nDon't share this code with others", "WhatsApp", "SIGN_UP", "SMS"),
    ("42001", "Telegram code: {c5}\n\nYou can also tap on this link to log in:\nhttps://t.me/login/{c5}", "Telegram", "LOGIN", "SMS"),
    ("+12025550111", "Your LinkedIn verification code is {c}.", "LinkedIn", "VERIFICATION", "SMS"),
    ("NETFLIX", "Your Netflix verification code is {c}. It expires in 15 minutes.", "Netflix", "VERIFICATION", "SMS"),
    ("729725", "PayPal: Your security code is {c}. Your code expires in 10 minutes. Please don't reply.", "PayPal", None, "SMS"),
    ("+15005550006", "Your Airbnb verification code is: {c}", "Airbnb", "VERIFICATION", "SMS"),
    ("+12025550155", "Your Uber code: {c4}. Never share this code. Reply STOP ALL to 89203 to unsubscribe.", "Uber", None, "SMS"),
    ("+447700900456", "Revolut: {c3} is your verification code. Never share it, not even with Revolut staff.", "Revolut", "VERIFICATION", "SMS"),
    ("+447700900789", "Wise: Your login code is {c}. Don't share it.", "Wise", "LOGIN", "SMS"),
    ("com.google.android.gm", "Steam Guard code: {a5}", "Steam", None, "com.google.android.gm"),
    ("com.google.android.gm", "Discord: Your verification code is {c}. It expires in 10 minutes.", "Discord", "VERIFICATION", "com.google.android.gm"),
    ("com.microsoft.office.outlook", "GitHub: Your sign-in verification code is {c}. It will expire in 10 minutes.", "GitHub", "LOGIN", "com.microsoft.office.outlook"),
    ("com.google.android.gm", "Slack confirmation code: {a3}", "Slack", None, "com.google.android.gm"),
    ("com.whatsapp", "HDFC Bank: OTP for your HDFC Bank account login is {c}. Do not share it.", "HDFC Bank", "LOGIN", "com.whatsapp"),
    ("org.telegram.messenger", "Login code: {c5}. Do not give this code to anyone, even if they say they are from Telegram!", "Telegram", "LOGIN", "org.telegram.messenger"),
    ("com.google.android.gm", "Your Coinbase verification code is {c}. Don't share this code with anyone.", "Coinbase", "VERIFICATION", "com.google.android.gm"),
    ("com.google.android.gm", "Zoom: Your verification code is {c}. This code will expire in 10 minutes.", "Zoom", "VERIFICATION", "com.google.android.gm"),
    ("com.microsoft.office.outlook", "Dropbox: Your security code is {c}. Enter it to sign in.", "Dropbox", "LOGIN", "com.microsoft.office.outlook"),
    ("com.google.android.gm", "Stripe: your verification code is {c}", "Stripe", "VERIFICATION", "com.google.android.gm"),
    ("com.phonepe.app", "{c} is your OTP for PhonePe wallet top-up of Rs 500. Do not share.", "PhonePe", "TRANSACTION", "com.phonepe.app"),
    ("in.amazon.mShop.android.shopping", "Your delivery OTP is {c4}. Share it with the delivery associate.", "Amazon", "DELIVERY", "in.amazon.mShop.android.shopping"),
    ("+12025550177", "Your Tinder code is {c} - don't share it with anyone.", "Tinder", None, "SMS"),
    ("+12025550188", "Binance: Your verification code is {c}. Valid for 30 minutes.", "Binance", "VERIFICATION", "SMS"),
    ("+12025550122", "[Snapchat] Your code is {c}. Don't share it.", "Snapchat", None, "SMS"),
    ("+12025550133", "Your Signal code is: {c3}. Do not share this code.", "Signal", None, "SMS"),
]
for sender, tpl, issuer, purpose, source in intl:
    for _ in range(2):
        c = code(6)
        c4 = code(4)
        c5 = code(5)
        a5 = code(5, alnum=True)
        a3 = code(6, alnum=True)
        c3 = code(6)
        body = tpl.format(c=c, c4=c4, c5=c5, a5=a5, a3=a3[:3] + "-" + a3[3:], c3=c3[:3] + "-" + c3[3:])
        if "{c3}" in tpl:
            expect = c3
        elif "{c4}" in tpl:
            expect = c4
        elif "{c5}" in tpl:
            expect = c5
        elif "{a5}" in tpl:
            expect = a5
        elif "{a3}" in tpl:
            expect = None  # handled below
        else:
            expect = c
        if "{a3}" in tpl:
            # Hyphenated alphanumeric ("K7P-2QX"): the detector returns the joined form.
            expect = a3
        validity = None
        for phrase, mins in (("15 minutes", 15), ("10 minutes", 10), ("30 minutes", 30)):
            if phrase in body:
                validity = mins
        amt = 500.0 if "Rs 500" in body else None
        add("intl", sender, body, expect, issuer, purpose, validity, amt, source=source)

# Alphanumeric codes.
alnum = [
    ("VM-HDFCBK-S", "Your HDFC Bank NetBanking OTP is {a}. Valid for 5 mins. Do not share.", "HDFC Bank", "LOGIN", 5),
    ("+12025550166", "Your verification code is {a}. It expires in 10 minutes.", None, "VERIFICATION", 10),
    ("com.google.android.gm", "Netflix: Enter this code to sign in: {a}", "Netflix", "LOGIN", None),
    ("VK-IRCTCI-S", "IRCTC OTP: {a}. Valid for 10 mins.", "IRCTC", None, 10),
    ("+447700900321", "Your one-time passcode is {a}. Don't share this with anyone.", None, None, None),
]
for sender, tpl, issuer, purpose, validity in alnum:
    for _ in range(2):
        a = code(6, alnum=True)
        source = "com.google.android.gm" if sender.startswith("com.") else "SMS"
        add("alnum", sender, tpl.format(a=a), a, issuer, purpose, validity, source=source)

# --------------------------------------------------------------------------- negatives

neg = []


def N(sender, body, category="neg"):
    neg.append((sender, body, category))


for sender, bname, issuer in BANKS[:12]:
    a, p = amount()
    N(sender, f"Rs.{fmt_inr(a, p)} debited from {bname} A/c XX{last4()} on {date()} to VPA {rng.choice(['merchant', 'rahul.k', 'shop'])}@ybl (UPI Ref No {ref()}). Not you? Call 1800{ref(7)} to report. Never share your OTP/PIN.", "neg-bank")
    a, p = amount()
    N(sender, f"Dear Customer, INR {fmt_inr(a, p)} credited to your A/c XX{last4()} on {date()} by NEFT. Avl Bal: INR {fmt_inr(rng.randint(1000, 90000), '.00')}. {bname} never asks for OTP.", "neg-bank")
    a, p = amount()
    N(sender, f"Spent Rs {fmt_inr(a, p)} on {bname} Card XX{last4()} at {rng.choice(MERCHANTS)} on {date()}. Avl Lmt: Rs {fmt_inr(rng.randint(10000, 200000))}. Not you? SMS BLOCK {last4()} to {mobile()}. Do not share OTP.", "neg-bank")

N("VM-HDFCBK-S", f"Update: Your A/c XX{last4()} has been debited for Rs 1,250.00 on 12-Mar-25. Info: IMPS/{ref()}/Rahul. Avl bal Rs 23,456.78. Never share OTP or PIN.", "neg-bank")
N("AD-ICICIT-S", f"ICICI Bank Acct XX{last4()} debited for Rs 4,999.00 on 05-Apr-25; AMAZON PAY credited. UPI:{ref()}. Call 18002662 for dispute. Never share OTP.", "neg-bank")
N("JM-SBIOTP-S", f"Dear SBI User, your A/c X{last4()}-debited by 2000.0 on date 14Apr25 trf to RAHUL Refno {ref()}. If not done by u, fwd this SMS to {mobile()}/Call 1800111109 -SBI", "neg-bank")
N("VK-AXISBK-S", f"INR 15000.00 debited A/c no. XX{last4()} 18-04-25, 14:32:11 UPI/P2A/{ref()}/SNEHA. Not you? SMS BLOCKUPI Cust ID to 919951860002 Axis Bank", "neg-bank")
N("BZ-KOTAKB-S", f"Sent Rs.2500.00 from Kotak Bank AC X{last4()} to priya.s@okhdfcbank on 22-04-25.UPI Ref {ref()}. Not you, kotak.com/KBANKT/Fraud", "neg-bank")
N("VM-HDFCBK-S", f"Your HDFC Bank Credit Card XX{last4()} statement is ready. Total due: Rs 18,432.50. Min due: Rs 920.00. Due date: 15-May-2025. Never share OTP with anyone.", "neg-bill")
N("AD-SBICRD-S", f"Payment of Rs. 12,500 received towards your SBI Card ending {last4()} on 03/05/2025. Available limit Rs. 1,02,300. Never share your card OTP/CVV.", "neg-bill")
N("VM-IDFCFB-S", f"EMI of Rs 4,567 for loan A/c {ref(10)} will be debited on 05-06-2025. Maintain sufficient balance. IDFC FIRST Bank never asks for OTP.", "neg-bill")
N("JD-CANBNK-S", f"Your Canara Bank FD No {ref(11)} of Rs 50000 matured on 01/06/2025. Maturity amount Rs 53,412 credited to A/c XX{last4()}.", "neg-bank")
N("AD-INDUSB-S", f"Cheque no. 004512 for Rs 7,800 presented on 10-06-25 in A/c XX{last4()} has been cleared. Do not share OTP/PIN with anyone.", "neg-bank")
N("VM-HDFCBK-S", f"Alert: OTP for txn on HDFC Bank card XX{last4()} was entered incorrectly 3 times. If not you, call 1800 202 6161 immediately.", "neg-otp-notice")
N("AD-ICICIT-S", "Your OTP has been successfully verified. Your ICICI Bank NetBanking password has been reset. If not done by you, call 1800 1080.", "neg-otp-notice")
N("JM-SBIOTP-S", f"OTP has been sent to your registered mobile number ending with {last4()}. Please do not share OTP with anyone. -SBI", "neg-otp-notice")
N("VK-PHONPE-S", "PhonePe never asks for your OTP, UPI PIN or card details. Do not share them with anyone over call or SMS. Report fraud at 1930.", "neg-otp-notice")
N("AX-UIDAI-S", f"Your Aadhaar XX{last4()} was used for authentication on {date()} at 14:22 via OTP. If not you, call 1947. -UIDAI", "neg-otp-notice")
N("VM-AMAZON-S", f"Your order #{rng.randint(401, 408)}-{ref(7)}-{ref(7)} will be delivered today. An OTP will be sent to you for delivery confirmation.", "neg-otp-notice")
N("JD-FLPKRT-S", f"Your Flipkart order OD{ref(18)} for Rs 1,299 has been shipped. Delivery OTP will be shared on the day of delivery.", "neg-otp-notice")
N("AD-GPAYIN-S", "Someone tried to sign in to your Google Pay account. If this wasn't you, change your PIN. Never share your verification code.", "neg-otp-notice")
N("+12025550143", "Google: Your verification code was used to sign in on a new Windows device. If this wasn't you, secure your account.", "neg-otp-notice")
N("JM-PAYTMB-S", "Paytm Alert: 3 incorrect OTP attempts. Your login has been temporarily blocked for 30 minutes.", "neg-otp-notice")

promos = [
    "Get FLAT 50% OFF on your next order! Use code SAVE50 at checkout. Valid till 31-12-2025. T&C apply.",
    "Swiggy: Hungry? Use code TRYNEW for 60% off up to Rs 120 on your first 3 orders!",
    "Zomato Gold: Apply code GOLD99 and get membership at just Rs 99. Hurry, offer ends tonight!",
    "Myntra End of Reason Sale is LIVE! Extra 10% off with code MYNTRA10. Shop now: myntr.in/x9",
    "Your Amazon gift card voucher code is AQ7K-29XW-PLM4. Redeem at amazon.in/redeem before 30-06-2026.",
    "Recharge with Rs 299 and get 2GB/day for 28 days. Use promo code JIO299 on MyJio app.",
    "Dear Customer, use referral code RAHUL2024 and earn Rs 100 cashback on your friend's first txn.",
    "Flipkart Big Billion Days: Use coupon BBD2025 for extra Rs 500 off on orders above Rs 4999.",
    "Your coupon code for 20% discount at Nykaa is NYK20OFF. Valid till 15 Aug 2025.",
    "Uber: Ride with code RIDE40 for 40% off your next 5 trips. Max discount Rs 75 per trip.",
    "Dominos: Order now & use code PIZZA149 to get a medium pizza at just Rs 149!",
    "BookMyShow: Use code BMS250 for Rs 250 off on movie tickets this weekend. Offer valid for new users.",
]
senders = ["VM-OFFERS-P", "JD-SWIGGY-P", "AD-ZOMATO-P", "VK-MYNTRA-P", "BZ-AMAZON-P", "JM-JIOINF-P", "VM-PAYTMB-P", "AD-FLPKRT-P", "JD-NYKAAC-P", "VK-UBERIN-P", "BZ-DOMINO-P", "JM-BMSHOW-P"]
for s, b in zip(senders, promos):
    N(s, b, "neg-promo")

misc = [
    ("JD-IRCTCI-S", f"PNR:{ref(10)},TRN:12951,DOJ:15-06-25,SL,NDLS-BCT,Dep:16:35, RAHUL,S4 34. Chart prepared. IRCTC"),
    ("VM-INDIGO-S", "Your IndiGo booking is confirmed. Booking reference (PNR) is X7KLM2. Flight 6E 2134 DEL-BOM on 20 Jun 2025, 06:15."),
    ("AD-JIOINF-S", f"Recharge of Rs 239 successful for Jio number {mobile()}. Validity 28 days. Txn ID: BR000{ref(8)}."),
    ("VK-AIRTEL-S", "You have used 80% of your daily data quota of 1.5 GB. Recharge now at airtel.in/prepaid."),
    ("BZ-BESCOM-S", f"Dear consumer, electricity bill of Rs 1,842 for account no {ref(10)} is due on 25-06-2025. Pay at bescom.co.in."),
    ("JM-DOMINO-S", "Your Domino's order #4521 is out for delivery. Our rider Ramesh will reach in 20 mins."),
    ("VM-SWIGGY-S", "Your order from Burger King has been delivered. Rate your experience at swig.gy/rate. Order ID 162834590."),
    ("AD-ZOMATO-S", "Your Zomato order 4829173651 is being prepared. Track at zoma.to/t"),
    ("+919876543210", "Hey, are we still meeting at 5:30 near the metro station? Call me on 9876543210."),
    ("+919811122233", "Happy birthday bhai! Party at my place on 14th, flat 1203, tower B."),
    ("+919800011122", "Mummy ka number 9988776655 hai, unko call kar lena. Address: House no 2145, Sector 15."),
    ("+918765432109", "Meeting moved to 3:45 PM. Room 4021, 4th floor. Dial-in code 2384 6619 for those remote."),
    ("VK-APOLLO-S", "Your appointment with Dr. Sharma is confirmed for 18-06-2025 at 11:30 AM. Token no 45. Apollo Hospitals."),
    ("BZ-HPCLSM-S", "Your LPG cylinder booking no 1234567 is confirmed. Delivery in 2 days. HP Gas."),
    ("JD-BLUDRT-S", f"Your shipment AWB {ref(11)} has been delivered on 12-06-2025 at 14:05. Blue Dart."),
    ("AD-DTDCIN-S", f"DTDC: Consignment {ref(9)} is out for delivery. Contact our agent at {mobile()}."),
    ("VM-LICIND-S", f"Premium of Rs 12,345 for policy no {ref(9)} is due on 28-06-2025. Pay online at licindia.in."),
    ("JM-EPFOHO-S", f"Dear Member, your EPF contribution of Rs 3,600 for 052025 has been credited. UAN {ref(12)}. Bal Rs 2,45,678. -EPFO"),
    ("VK-ITDEFL-S", f"Refund of Rs 8,450 for AY 2024-25 has been credited to your bank account XX{last4()}. -Income Tax Department"),
    ("AX-UIDAI-S", f"Your Aadhaar update request URN {ref(14)} dated 10-06-2025 has been processed successfully. -UIDAI"),
    ("BZ-GSTIND-S", f"GSTR-3B for period 052025 filed successfully. ARN AA270525{ref(6)}. -GSTN"),
    ("JD-VAHAAN-S", "Your vehicle DL 3C AB 1234 registration renewal application 2025061234 is approved."),
    ("VM-COWIN-S", "Your vaccination certificate is ready. Beneficiary reference ID 61234567890123. -CoWIN"),
    ("AD-HDFCBK-S", f"Your complaint no 2025061234 has been registered. We will resolve it within 7 working days. -HDFC Bank"),
    ("JM-SBIOTP-S", "Your SBI customer ID 87654321 is linked with mobile. For security, do not share OTP/PIN with anyone."),
    ("VK-NETFLX-S", "Your Netflix membership of Rs 649 will renew on 05-07-2025. Manage at netflix.com/account."),
    ("+12025550143", "Your Google One storage is 95% full (14.3 GB of 15 GB). Upgrade to 100 GB for $1.99/month."),
    ("+447700900123", "Your Apple subscription for iCloud+ 200GB (GBP 2.99/month) has been renewed. Order ID MK7P2Q9XLL."),
    ("BZ-PAYTMB-S", f"Paytm: Rs 150 cashback credited to your wallet for txn ID {ref(11)}. Wallet bal Rs 1,234.50"),
    ("JD-MOBIKW-S", "MobiKwik: You received 250 SuperCash in your wallet. Expires on 30-06-2025."),
    ("VM-CREDIN-S", "CRED: Your HDFC credit card bill of Rs 23,456 is due in 3 days. Pay now to earn 2345 CRED coins."),
    ("AD-OLACAB-S", "Your Ola ride with driver Suresh (KA 05 MN 4521) is arriving in 4 mins. Ride fare Rs 245."),
    ("JM-UBERIN-S", "Thanks for riding with Uber. Total fare Rs 312.45 for trip on 14 Jun 2025 at 09:12 PM."),
    ("VK-AMAZON-S", "Refund of Rs 1,499.00 for order 404-1234567-7654321 has been initiated. It will reflect in 5-7 business days."),
    ("BZ-MMTRIP-S", "Your hotel booking at Taj Palace for 2 nights from 20 Jun 2025 is confirmed. Booking ID NH7812345678."),
    ("JD-ZERODH-S", f"Rs 25,000 added to your Zerodha account. Funds will reflect in 30 mins. Client ID AB1234."),
    ("VM-GROWWS-S", "Your SIP of Rs 5,000 in Axis Bluechip Fund has been processed. NAV 52.34 on 10-06-2025. Folio 91234567."),
    ("AD-TATNEU-S", "You earned 120 NeuCoins on your Croma purchase of Rs 12,000. Total NeuCoins: 2,345."),
    ("+919900112233", "Your verification is pending. Please call our office at 080-41234567 between 10 AM and 6 PM."),
    ("JM-AIRTEL-S", "Your Airtel bill of Rs 799.00 for 9876XXXX10 is generated. Due date 18-06-2025. Pay via Airtel Thanks app."),
    ("VK-JIOINF-S", "Jio: 1.5GB high speed data for 2 days added. Validity till 22-06-2025 23:59. Dial 1991 to check balance."),
    ("BZ-SWIGGY-S", "Swiggy One membership activated! Valid till 10-09-2025. Enjoy free delivery on orders above Rs 199."),
    ("JD-RAPIDO-S", "Your Rapido captain Vijay (KA01AB1234) has arrived at the pickup point. Fare Rs 89."),
    ("VM-IRCTCI-S", "Ticket booked: PNR 4512398765, Train 12627, Date 25-06-2025, Coach B2, Seat 45. Fare Rs 1,845."),
    ("AD-PHONPE-S", f"Paid Rs 340 to Ramesh Kirana via PhonePe. UPI Ref: {ref()}. Check balance in app."),
    ("JM-GPAYIN-S", f"You paid Rs 1,200 to Sharma Electricals. UPI transaction ID {ref()}."),
    ("VK-BHIMUP-S", f"Your UPI PIN for A/c XX{last4()} was changed successfully on {date()} at 18:42. If not you, call 1800 120 1740."),
    ("BZ-HDFCBK-S", "Your Debit Card PIN has been generated successfully for card ending 4821. Use it at any ATM."),
    ("JD-ICICIT-S", "Your ICICI Bank account statement for May 2025 has been sent to your registered email. Password is your DOB in DDMMYYYY format."),
    ("VM-SBICRD-S", "Your SBI Card PIN has been reset. Card XX4532. If not you, call 1860 180 1290."),
    ("AD-AXISBK-S", "Reminder: Rs 2,345 auto-debit for Netflix on Axis Bank Card XX9876 on 05-07-2025."),
    ("JM-KOTAKB-S", "Kotak811: Your FD of Rs 1,00,000 @ 7.25% p.a. for 365 days is booked. FD No 9876543210."),
    ("VK-YESBNK-S", f"Rs 5,000 withdrawn from ATM ID SPCNA123 on 15-06-25 14:20 using Yes Bank Card XX{last4()}. Bal Rs 12,345.67"),
    ("BZ-FEDBNK-S", "Federal Bank: Your mobile banking registration code is pending. Visit branch with ID proof. Code expires 30-06-2025."),
    ("+919811223344", "Bhai 2500 bhej de, kal wapas kar dunga. GPay number 9811223344."),
    ("+919822334455", "Your order total is 1450. Pay at counter 3. Token 0042."),
    ("VM-DMART-S", "Thank you for shopping at DMart. Bill no 2345 dated 15-06-2025, amount Rs 3,456.78."),
    ("AD-REDBUS-S", "Your bus ticket TS1234567890 for Bangalore to Chennai on 21-06-2025 is confirmed. Seat 12A, Boarding 21:30."),
    ("JM-PVRCIN-S", "Booking ID 123456 confirmed for Kalki at PVR Forum, Screen 4, 20-06-2025 7:30 PM. Seats H12, H13."),
    ("VK-PRACTO-S", "Your lab test report for booking 7654321 is ready. Download from Practo app."),
]
for s, b in misc:
    N(s, b, "neg-misc")

notif_neg = [
    ("com.whatsapp", "Rahul: Send me the 2450 for dinner, also my new number is 9876501234"),
    ("com.google.android.gm", "Your order #112-3456789-1234567 has shipped. Arriving Tuesday."),
    ("com.google.android.gm", "Invoice INV-20250615 for $49.00 from Figma is attached."),
    ("com.microsoft.office.outlook", "Meeting: Q2 review, 15 June 2025 4:00 PM - 5:00 PM, Room 2034"),
    ("org.telegram.messenger", "Crypto Signals: BTC 67450 target 69000 stop loss 65800"),
    ("com.google.android.gm", "Your security code was used to sign in to your account. If this wasn't you, reset your password."),
    ("com.whatsapp", "Mom: Flight number 6E 2134 lands at 8:45, pickup from terminal 2 gate 4"),
    ("com.phonepe.app", "You received Rs 1,500 from Priya Sharma. UPI Ref 512345678901."),
    ("net.one97.paytm", "Electricity bill of Rs 1,234 paid successfully. Order ID 20250615123456."),
    ("com.google.android.gm", "Your one-time password request was cancelled. No action needed."),
]
for pkg, b in notif_neg:
    N(pkg, b, "neg-notif")

for sender, body, cat in neg:
    source = sender if sender.startswith("com.") or sender.startswith("org.") or sender.startswith("net.") or sender.startswith("in.") else "SMS"
    add(cat, sender, body, None, source=source)

out = os.path.join(os.path.dirname(__file__), "..", "app", "src", "test", "resources", "otp", "otp_corpus.json")
os.makedirs(os.path.dirname(out), exist_ok=True)
with open(out, "w", encoding="utf-8") as f:
    json.dump(SAMPLES, f, ensure_ascii=False, indent=1)
pos = sum(1 for s in SAMPLES if s["code"])
print(f"{len(SAMPLES)} samples: {pos} positive, {len(SAMPLES) - pos} negative -> {os.path.normpath(out)}")
