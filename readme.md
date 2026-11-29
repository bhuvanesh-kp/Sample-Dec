# Job Scheduler creation in SD

### Build a general-purpose distributed job scheduler framework in Go.
#### Tasks:
    - [] Create a API gateway
    - [] Create Load balancer for the application
    - [] Create Scheduler service
    - [] Create Executor service

#### Task_1
1. Initial idea is to create a API gateway from scratch,  
 but for the initial stage lets try to go with some open source tools for it and test out its working and efectiveness.  
 The following are the possible suggestions taken into:  
    * Tyk
    * Apache APISIX
    * KrakenD