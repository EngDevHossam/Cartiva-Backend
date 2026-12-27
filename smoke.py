"""Integration tests against a disposable running Cartiva database."""
import json
import uuid
from urllib.request import Request,urlopen
from urllib.error import HTTPError

def api(route,data=None,token=None,method=None,status=200):
    headers={"Content-Type":"application/json"}
    if token:
        headers["Authorization"]="Bearer "+token
    req=Request("http://127.0.0.1:8090/"+route,None if data is None else json.dumps(data).encode(),headers,method=method)
    try:
        with urlopen(req,timeout=20) as response:
            assert response.status==status
            return json.load(response)
    except HTTPError as error:
        if error.code!=status:
            raise
        return None

products=api("products?limit=4")
assert len(products)==4 and products[1]==api("products?offset=1&limit=1")[0]
assert api("products?q=nike&category=shoes")[0]["id"]==products[0]["id"]
api("basket",status=401)
creds=dict(username="test_"+uuid.uuid4().hex[:12],password=uuid.uuid4().hex)
user=api("auth/register",creds)
api("auth/register",creds,status=409)
api("auth/login",dict(creds,password="bad_password"),status=401)
logged=api("auth/login",creds)
refresh=dict(refresh=logged["refresh"])
tokens=api("auth/refresh",refresh)
api("auth/refresh",refresh,status=401)
token=tokens["access"]
p=products[0]
cart=dict(lines=[dict(item=dict(p,cents=1),count=2)],saved=[products[1]["id"]],orders=[])
saved=api("basket",cart,token,"PUT")
assert saved["lines"][0]["item"]["cents"]==p["cents"] and saved["saved"]==cart["saved"]
cart["lines"][0]["count"]=0
api("basket",cart,token,"PUT",400)
assert api("basket",token=token)==saved
other=api("auth/register",dict(creds,username=creds["username"]+"b"))
assert not api("basket",token=other["access"])["lines"]
api("status/unknown",token=token,status=404)
order=api("orders/demo",{},token)
assert not order["lines"] and len(order["orders"])==1
api("orders/demo",{},token,status=400)
assert api("orders",token=token)==order["orders"]
api("auth/logout",dict(refresh=tokens["refresh"]))
api("auth/refresh",dict(refresh=tokens["refresh"]),status=401)
print("PASS: catalog, pagination, search, registration, login, refresh rotation, logout, ownership, server pricing, rollback, favorites, orders and duplicate checkout")
